package com.bigjefrey.myradio

import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.bigjefrey.myradio.ui.theme.MyRadioTheme

class MainActivity : ComponentActivity() {

    private lateinit var mediaBrowser: MediaBrowserCompat
    private var mediaController: MediaControllerCompat? = null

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
                    val modifier = Modifier.padding(innerPadding)
                    RadioScreen(
                        modifier = modifier,
                        getIsPlaying = { isPlaying() },
                        onTogglePlay = { togglePlayPause() },
                        onStop = { stopPlayback() }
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
            }
        }
    }

    private val controllerCallback = object : MediaControllerCompat.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackStateCompat?) {
            // Compose UI pulls state via isPlaying(), so nothing to push here.
        }
    }

    private fun isPlaying(): Boolean {
        val state = mediaController?.playbackState ?: return false
        return state.state == PlaybackStateCompat.STATE_PLAYING ||
                state.state == PlaybackStateCompat.STATE_BUFFERING
    }

    private fun togglePlayPause() {
        val controller = mediaController ?: return
        val state = controller.playbackState
        if (state == null || state.state == PlaybackStateCompat.STATE_PAUSED ||
            state.state == PlaybackStateCompat.STATE_STOPPED ||
            state.state == PlaybackStateCompat.STATE_NONE
        ) {
            controller.transportControls.play()
        } else {
            controller.transportControls.pause()
        }
    }

    private fun stopPlayback() {
        mediaController?.transportControls?.stop()
    }
}

@Composable
fun RadioScreen(
    modifier: Modifier = Modifier,
    getIsPlaying: () -> Boolean,
    onTogglePlay: () -> Unit,
    onStop: () -> Unit
) {
    var localIsPlaying by remember { mutableStateOf(getIsPlaying()) }

    // Simple polling of controller state when recomposed
    localIsPlaying = getIsPlaying()

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (localIsPlaying) "Playing in car / service" else "Stopped"
        )

        Spacer(modifier = Modifier.height(16.dp))

        Button(onClick = {
            onTogglePlay()
            localIsPlaying = getIsPlaying()
        }) {
            Text(if (localIsPlaying) "Pause" else "Play")
        }

        Spacer(modifier = Modifier.height(8.dp))

        Button(onClick = {
            onStop()
            localIsPlaying = getIsPlaying()
        }) {
            Text("Stop")
        }
    }
}

@Preview(showBackground = true)
@Composable
fun GreetingPreview() {
    MyRadioTheme {
        RadioScreen(
            getIsPlaying = { false },
            onTogglePlay = {},
            onStop = {}
        )
    }
}