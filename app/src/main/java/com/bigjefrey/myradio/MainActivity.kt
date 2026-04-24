package com.bigjefrey.myradio

import android.graphics.Bitmap
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.bigjefrey.myradio.ui.theme.MyRadioTheme

class MainActivity : ComponentActivity() {

    private lateinit var mediaBrowser: MediaBrowserCompat
    private var mediaController: MediaControllerCompat? = null

    private val _playbackState = mutableStateOf(PlaybackStateCompat.STATE_NONE)
    private val _title = mutableStateOf("Antyradio")
    private val _artist = mutableStateOf("Radio na \u017cywo")
    private val _albumArt = mutableStateOf<Bitmap?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        mediaBrowser = MediaBrowserCompat(
            this,
            android.content.ComponentName(this, RadioService::class.java),
            browserConnectionCallback,
            null
        )

        setContent {
            MyRadioTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    RadioScreen(
                        modifier = Modifier.padding(innerPadding),
                        playbackState = _playbackState.value,
                        title = _title.value,
                        artist = _artist.value,
                        albumArt = _albumArt.value,
                        onTogglePlay = { togglePlay() }
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        mediaBrowser.connect()
    }

    override fun onStop() {
        mediaController?.unregisterCallback(controllerCallback)
        MediaControllerCompat.setMediaController(this, null)
        if (mediaBrowser.isConnected) {
            mediaBrowser.disconnect()
        }
        super.onStop()
    }

    private val browserConnectionCallback = object : MediaBrowserCompat.ConnectionCallback() {
        override fun onConnected() {
            val token = mediaBrowser.sessionToken
            mediaController = MediaControllerCompat(this@MainActivity, token).also { controller ->
                controller.registerCallback(controllerCallback)
                MediaControllerCompat.setMediaController(this@MainActivity, controller)
                _playbackState.value = controller.playbackState?.state
                    ?: PlaybackStateCompat.STATE_NONE
                syncMetadata(controller.metadata)
            }
        }
    }

    private val controllerCallback = object : MediaControllerCompat.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackStateCompat?) {
            _playbackState.value = state?.state ?: PlaybackStateCompat.STATE_NONE
        }

        override fun onMetadataChanged(metadata: MediaMetadataCompat?) {
            syncMetadata(metadata)
        }
    }

    private fun syncMetadata(metadata: MediaMetadataCompat?) {
        _title.value =
            metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE) ?: "Antyradio"
        _artist.value =
            metadata?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST) ?: "Radio na \u017cywo"
        _albumArt.value =
            metadata?.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART)
    }

    private fun togglePlay() {
        val controller = mediaController ?: return
        val state = controller.playbackState
        if (state == null || state.state == PlaybackStateCompat.STATE_STOPPED ||
            state.state == PlaybackStateCompat.STATE_NONE
        ) {
            controller.transportControls.play()
        } else {
            controller.transportControls.stop()
        }
    }
}

@Composable
fun RadioScreen(
    modifier: Modifier = Modifier,
    playbackState: Int,
    title: String,
    artist: String,
    albumArt: Bitmap?,
    onTogglePlay: () -> Unit
) {
    val isPlaying = playbackState == PlaybackStateCompat.STATE_PLAYING
    val isBuffering = playbackState == PlaybackStateCompat.STATE_BUFFERING

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Album art / Station logo
        Card(
            modifier = Modifier.size(280.dp),
            shape = RoundedCornerShape(24.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            if (albumArt != null) {
                Image(
                    bitmap = albumArt.asImageBitmap(),
                    contentDescription = "Album art",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Image(
                    painter = painterResource(R.drawable.antyradio),
                    contentDescription = "Antyradio",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }
        }

        Spacer(Modifier.height(32.dp))

        // Song title
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(4.dp))

        // Artist
        Text(
            text = artist,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(16.dp))

        // Status indicator
        AnimatedContent(
            targetState = when {
                isPlaying -> "playing"
                isBuffering -> "buffering"
                else -> "idle"
            },
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "status"
        ) { status ->
            when (status) {
                "playing" -> {
                    Surface(
                        color = Color(0xFFCC0000),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "\u25CF LIVE",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(
                                horizontal = 12.dp,
                                vertical = 4.dp
                            )
                        )
                    }
                }

                "buffering" -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "\u0141\u0105czenie\u2026",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                else -> {
                    Spacer(Modifier.height(20.dp))
                }
            }
        }

        Spacer(Modifier.height(40.dp))

        // Play / Stop toggle
        FilledIconButton(
            onClick = onTogglePlay,
            modifier = Modifier.size(80.dp),
            shape = CircleShape
        ) {
            if (isBuffering) {
                CircularProgressIndicator(
                    modifier = Modifier.size(36.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 3.dp
                )
            } else {
                Icon(
                    imageVector = if (isPlaying) Icons.Filled.Stop
                        else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "Stop" else "Play",
                    modifier = Modifier.size(40.dp)
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun RadioScreenPreview() {
    MyRadioTheme {
        RadioScreen(
            playbackState = PlaybackStateCompat.STATE_PLAYING,
            title = "Californication",
            artist = "Red Hot Chili Peppers",
            albumArt = null,
            onTogglePlay = {}
        )
    }
}