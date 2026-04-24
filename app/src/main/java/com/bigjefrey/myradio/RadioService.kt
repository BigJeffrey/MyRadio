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
        const val RECENT_ROOT_ID = "recent_root"
        const val MEDIA_ID_RADIO = "radio_live"

        private const val STREAM_BASE =
            "https://hub.radiostream.pl/stream.pls?radio=8602&type=none&dist=zet&app=none&coding="
        private const val STREAM_SUFFIX = "&redirect=true"

        const val PREFS_NAME = "radio_prefs"
        const val PREF_STREAM_QUALITY = "stream_quality"
        const val PREF_METADATA_INTERVAL = "metadata_interval"
        const val QUALITY_AAC = "aac"   // AAC+ 64 kbps
        const val QUALITY_MP3 = "mp3"   // MP3 128 kbps
        const val DEFAULT_METADATA_INTERVAL = 10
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

        updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)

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
            // Schedule the next fetch
            metadataHandler.postDelayed(metadataRunnable, getMetadataIntervalMs())
        }
    }

    private fun getMetadataIntervalMs(): Long {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val seconds = prefs.getInt(PREF_METADATA_INTERVAL, DEFAULT_METADATA_INTERVAL)
        return seconds * 1000L
    }

    private fun downloadCover(url: String) {
        MetadataFetcher.downloadImage(url) { result ->
            result.onSuccess { bitmap ->
                currentCover = bitmap
                updateMetadata(lastArtist, lastTitle, bitmap)
            }
        }
    }

    private fun getStreamUrl(): String {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val quality = prefs.getString(PREF_STREAM_QUALITY, QUALITY_AAC) ?: QUALITY_AAC
        return "$STREAM_BASE$quality$STREAM_SUFFIX"
    }

    private fun prepareAndPlay() {
        player.stop()
        player.clearMediaItems()
        val mediaItem = MediaItem.Builder()
            .setUri(getStreamUrl())
            .setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(1_500)
                    .build()
            )
            .build()
        player.setMediaItem(mediaItem)
        player.prepare()
        player.play()
    }

    private fun stopStream() {
        player.stop()
        player.clearMediaItems()
        updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
        metadataHandler.removeCallbacks(metadataRunnable)
        lastArtist = null
        lastTitle = null
        currentCover = null
    }

    // ==============================
    // ANDROID AUTO – ROOT
    // ===============================
    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot {
        // Android Auto sends this hint when it wants to resume the last media app.
        val isRecent = rootHints?.getBoolean(BrowserRoot.EXTRA_RECENT) ?: false
        return if (isRecent) BrowserRoot(RECENT_ROOT_ID, null) else BrowserRoot(ROOT_ID, null)
    }

    // ===============================
    // ANDROID AUTO – LISTA STACJI
    // ===============================
    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>
    ) {
        if (parentId != ROOT_ID && parentId != RECENT_ROOT_ID) {
            result.sendResult(mutableListOf())
            return
        }

        val radioItem = MediaBrowserCompat.MediaItem(
            MediaDescriptionCompat.Builder()
                .setMediaId(MEDIA_ID_RADIO)
                .setTitle(getString(R.string.station_name))
                .setSubtitle(getString(R.string.radio_live))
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
            prepareAndPlay()
            metadataHandler.removeCallbacks(metadataRunnable)
            metadataHandler.post(metadataRunnable)
        }

        // For a live stream pause == stop. Re-press play to restart from live edge.
        override fun onPause() = stopStream()

        override fun onStop() = stopStream()

        override fun onPrepare() {
            // Android Auto calls onPrepare() to resume the last media app.
            // For live radio, prepare == play immediately from the live edge.
            onPlay()
        }

        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            if (mediaId == MEDIA_ID_RADIO) {
                onPlay()
            }
        }

        override fun onPrepareFromMediaId(mediaId: String?, extras: Bundle?) {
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

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && (
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
            )) {
                // Live stream cannot resume from a stale buffer; stop completely.
                stopStream()
            }
        }
    }

    // ===============================
    // PLAYBACK STATE (SPINNER FIX)
    // ===============================
    private fun updatePlaybackState(state: Int) {
        val actions =
            PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_STOP or
                    PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID or
                    PlaybackStateCompat.ACTION_PREPARE or
                    PlaybackStateCompat.ACTION_PREPARE_FROM_MEDIA_ID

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
                title ?: getString(R.string.station_name)
            )
            .putString(
                MediaMetadataCompat.METADATA_KEY_ARTIST,
                artist ?: getString(R.string.radio_live)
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
        stopStream()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        metadataHandler.removeCallbacks(metadataRunnable)
        player.release()
        mediaSession.release()
        super.onDestroy()
    }
}
