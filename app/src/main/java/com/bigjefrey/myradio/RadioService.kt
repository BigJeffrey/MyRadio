package com.bigjefrey.myradio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media.MediaBrowserServiceCompat
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
class RadioService : MediaBrowserServiceCompat() {

    companion object {
        private const val TAG = "RadioService"
        const val ROOT_ID = "root"
        const val MEDIA_ID_RADIO = "radio_live"

        const val STREAM_URL =
            "https://hub.radiostream.pl/stream.pls?radio=8602&type=none&dist=zet&app=none&coding=aac&redirect=true"
    }

    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var player: ExoPlayer
    private var stationLogo: Bitmap? = null

    // Add these for periodic fetching
    private val metadataHandler = Handler(Looper.getMainLooper())
    private lateinit var metadataRunnable: Runnable
    private var lastArtist: String? = null
    private var lastTitle: String? = null
    private var currentCover: Bitmap? = null


    override fun onCreate() {
        super.onCreate()

        stationLogo = BitmapFactory.decodeResource(resources, R.drawable.antyradio)

        // 🎛 MediaSession
        mediaSession = MediaSessionCompat(this, "RadioService").apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                        MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            setCallback(mediaSessionCallback)
            isActive = true
        }

        sessionToken = mediaSession.sessionToken

        // ▶️ ExoPlayer (live-friendly buffering)
        // DefaultLoadControl buffers quite a lot; for live radio we want a small buffer
        // to stay close to real time.
        val loadControl = DefaultLoadControl.Builder()
            // minBufferMs, maxBufferMs, bufferForPlaybackMs, bufferForPlaybackAfterRebufferMs
            .setBufferDurationsMs(
                2_000,
                8_000,
                500,
                1_000
            )
            // Don't keep extra back buffer for a live stream.
            .setBackBuffer(0, false)
            // Prefer staying close to target time rather than filling a huge buffer.
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        val dataSourceFactory = OkHttpDataSource.Factory(okHttpClient)

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .build()
            .apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )

            addListener(playerListener)
        }

        updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)

        // Initialize the runnable that will fetch metadata
        metadataRunnable = Runnable {
            MetadataFetcher.fetch { result ->
                result.onSuccess { metadata ->

                    val songChanged =
                        metadata.artist != lastArtist ||
                                metadata.title != lastTitle

                    if (songChanged) {
                        lastArtist = metadata.artist
                        lastTitle = metadata.title

                        updateMetadata(
                            metadata.artist,
                            metadata.title,
                            currentCover ?: stationLogo
                        )

                        metadata.coverUrl?.let { url ->
                            downloadCover(url)
                        }
                    }
                }
            }
            // Schedule the next fetch after 10 seconds
            metadataHandler.postDelayed(metadataRunnable, 10000L)
        }
    }

    private fun downloadCover(url: String) {
        MetadataFetcher.downloadImage(url) { result ->
            result.onSuccess { bitmap ->
                currentCover = bitmap
                updateMetadata(lastArtist, lastTitle, bitmap)
            }
        }
    }

    // ==============================
    // ANDROID AUTO – ROOT
    // ===============================
    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot {
        return BrowserRoot(ROOT_ID, null)
    }

    // ===============================
    // ANDROID AUTO – LISTA STACJI
    // ===============================
    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>
    ) {
        if (parentId != ROOT_ID) {
            result.sendResult(mutableListOf())
            return
        }

        val radioItem = MediaBrowserCompat.MediaItem(
            MediaDescriptionCompat.Builder()
                .setMediaId(MEDIA_ID_RADIO)
                .setTitle("Antyradio")
                .setSubtitle("Radio na żywo")
                .build(),
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )

        result.sendResult(mutableListOf(radioItem))
    }

    // ===============================
    // MEDIA SESSION CALLBACK
    // ===============================
    private val mediaSessionCallback = object : MediaSessionCompat.Callback() {

        override fun onPlay() {
            mediaSession.isActive = true
            updateMetadata(null, null, stationLogo)

            // For a live stream, always (re)prepare from the live edge.
            // This avoids "resuming behind" after a pause.
            player.stop()
            player.clearMediaItems()
            val mediaItem = MediaItem.Builder()
                .setUri(STREAM_URL)
                // If the stream is HLS live, this nudges playback toward the live edge.
                // For non-live/non-HLS streams it will be ignored safely.
                .setLiveConfiguration(
                    MediaItem.LiveConfiguration.Builder()
                        .setTargetOffsetMs(1_500)
                        .build()
                )
                .build()
            player.setMediaItem(mediaItem)
            player.prepare()
            player.play()

            metadataHandler.removeCallbacks(metadataRunnable) // Remove old ones first
            metadataHandler.post(metadataRunnable)
        }

        override fun onPause() {
            // Treat pause like "stop live stream" so we don't keep buffering
            // and don't resume from an old buffered position.
            player.stop()
            player.clearMediaItems()
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)

            metadataHandler.removeCallbacks(metadataRunnable)
        }

        override fun onStop() {
            player.stop()
            player.clearMediaItems()
            updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)

            metadataHandler.removeCallbacks(metadataRunnable)
        }

        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            if (mediaId == MEDIA_ID_RADIO) {
                onPlay()
            }
        }
    }

    // ===============================
    // EXOPLAYER LISTENER (KLUCZ!)
    // ===============================
    private val playerListener = object : Player.Listener {

        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_BUFFERING -> {
                    updatePlaybackState(PlaybackStateCompat.STATE_BUFFERING)
                }

                Player.STATE_READY -> {
                    if (player.playWhenReady) {
                        updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
                    }
                }

                Player.STATE_ENDED -> {
                    updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "ExoPlayer error: ${error.errorCodeName}", error)
            updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
        }
    }

    // ===============================
    // PLAYBACK STATE (SPINNER FIX)
    // ===============================
    private fun updatePlaybackState(state: Int) {
        val actions =
            PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_STOP or
                    PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID

        val playbackState = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(
                state,
                PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN,
                1f
            )
            .build()

        mediaSession.setPlaybackState(playbackState)
    }

    // ===============================
    // METADATA (OBOWIĄZKOWE)
    // ===============================
    private fun updateMetadata(artist: String?, title: String?, cover: Bitmap?) {
        val metadataBuilder = MediaMetadataCompat.Builder()
            .putString(
                MediaMetadataCompat.METADATA_KEY_TITLE,
                title ?: "Antyradio" // Use a default value if title is null
            )
            .putString(
                MediaMetadataCompat.METADATA_KEY_ARTIST,
                artist ?: "Radio na żywo" // Use a default value if artist is null
            )
            .putLong(
                MediaMetadataCompat.METADATA_KEY_DURATION,
                -1L // -1L indicates a live stream with unknown duration
            )
            .putBitmap(
                MediaMetadataCompat.METADATA_KEY_ALBUM_ART,
                cover ?: stationLogo
            )

        mediaSession.setMetadata(metadataBuilder.build())
    }

    override fun onUnbind(intent: Intent?): Boolean {
        // When Android Auto (or any MediaBrowser client) disconnects, make sure
        // we stop loading/buffering in the background.
        player.stop()
        player.clearMediaItems()
        metadataHandler.removeCallbacks(metadataRunnable)
        updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        metadataHandler.removeCallbacks(metadataRunnable)
        player.release()
        mediaSession.release()
        super.onDestroy()
    }
}
