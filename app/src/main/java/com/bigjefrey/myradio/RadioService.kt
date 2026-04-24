package com.bigjefrey.myradio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media.MediaBrowserServiceCompat
import androidx.media.app.NotificationCompat as MediaNotificationCompat
import androidx.media.session.MediaButtonReceiver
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

        private const val NOTIFICATION_ID = 1
        private const val CHANNEL_ID = "radio_playback"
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

        createNotificationChannel()

        // 🎛 MediaSession
        mediaSession = MediaSessionCompat(this, "RadioService").apply {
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
                    metadataHandler.post {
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

                            currentCover = null

                            metadata.coverUrl?.let { url ->
                                downloadCover(url)
                            }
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
                Log.d(TAG, "Cover downloaded: ${bitmap.width}x${bitmap.height}")
                currentCover = bitmap
                metadataHandler.post {
                    updateMetadata(lastArtist, lastTitle, bitmap)
                }
            }
            result.onFailure { e ->
                Log.e(TAG, "Cover download failed: ${e.message}")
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
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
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
    // ANDROID AUTO – LIST OF STATIONS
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
            ServiceCompat.startForeground(
                this@RadioService,
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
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
    // EXOPLAYER LISTENER (KEY!)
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

                Player.STATE_IDLE -> {
                    // Player reset or not yet prepared — no action needed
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

        // Keep notification in sync with playback state
        if (state == PlaybackStateCompat.STATE_PLAYING || state == PlaybackStateCompat.STATE_BUFFERING) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    // ===============================
    // METADATA (REQUIRED)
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

        // Update the foreground notification with new metadata
        if (player.isPlaying) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.station_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.radio_live)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    private fun buildNotification(): android.app.Notification {
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val meta = mediaSession.controller.metadata
        val title = meta?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
            ?: getString(R.string.station_name)
        val artist = meta?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST)
            ?: getString(R.string.radio_live)
        val cover = meta?.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART)
            ?: stationLogo

        val isPlaying = player.isPlaying || player.playWhenReady

        val toggleAction = if (isPlaying) {
            NotificationCompat.Action(
                R.drawable.ic_stop,
                getString(R.string.action_stop),
                MediaButtonReceiver.buildMediaButtonPendingIntent(
                    this, PlaybackStateCompat.ACTION_STOP
                )
            )
        } else {
            NotificationCompat.Action(
                R.drawable.ic_play,
                getString(R.string.action_play),
                MediaButtonReceiver.buildMediaButtonPendingIntent(
                    this, PlaybackStateCompat.ACTION_PLAY
                )
            )
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(artist)
            .setLargeIcon(cover)
            .setSmallIcon(R.drawable.ic_play)
            .setContentIntent(contentIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(isPlaying)
            .setStyle(
                MediaNotificationCompat.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0)
            )
            .addAction(toggleAction)
            .build()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        // Don't stop playback if the service is running in the foreground (background playback).
        // The stream will be stopped via the notification Stop button or when the service is destroyed.
        if (!player.isPlaying) {
            stopStream()
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stopStream()
        player.release()
        mediaSession.release()
        super.onDestroy()
    }
}
