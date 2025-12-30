package com.bigjefrey.myradio

import android.os.Bundle
import androidx.media.MediaBrowserServiceCompat
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.audio.AudioAttributes
import com.google.android.exoplayer2.C

class RadioService : MediaBrowserServiceCompat() {

    companion object {
        const val ROOT_ID = "root"
        const val MEDIA_ID_RADIO = "radio_live"

        const val STREAM_URL =
            "https://28503.live.streamtheworld.com/ANTYRADIOAAC.aac"
    }

    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var player: ExoPlayer

    override fun onCreate() {
        super.onCreate()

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

        // ▶️ ExoPlayer
        player = ExoPlayer.Builder(this).build().apply {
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
    }

    // ===============================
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

            player.setMediaItem(MediaItem.fromUri(STREAM_URL))
            player.prepare()
            player.play()
        }

        override fun onPause() {
            player.pause()
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
        }

        override fun onStop() {
            player.stop()
            updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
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
                        updateMetadata()
                        updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
                    }
                }

                Player.STATE_ENDED -> {
                    updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
                }
            }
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
    private fun updateMetadata() {
        val metadata = MediaMetadataCompat.Builder()
            .putString(
                MediaMetadataCompat.METADATA_KEY_TITLE,
                "Antyradio"
            )
            .putString(
                MediaMetadataCompat.METADATA_KEY_ARTIST,
                "Radio na żywo"
            )
            .putLong(
                MediaMetadataCompat.METADATA_KEY_DURATION,
                -1L
            )

            .build()

        mediaSession.setMetadata(metadata)
    }

    override fun onDestroy() {
        player.release()
        mediaSession.release()
        super.onDestroy()
    }
}
