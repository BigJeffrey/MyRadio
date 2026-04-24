package com.bigjefrey.myradio

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.edit
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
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
    private val _title = mutableStateOf<String?>(null)
    private val _artist = mutableStateOf<String?>(null)
    private val _albumArt = mutableStateOf<Bitmap?>(null)
    private val _streamQuality = mutableStateOf(RadioService.QUALITY_AAC)
    private val _metadataInterval = mutableStateOf(RadioService.DEFAULT_METADATA_INTERVAL)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = getSharedPreferences(RadioService.PREFS_NAME, MODE_PRIVATE)
        _streamQuality.value = prefs
            .getString(RadioService.PREF_STREAM_QUALITY, RadioService.QUALITY_AAC)
            ?: RadioService.QUALITY_AAC
        _metadataInterval.value = prefs
            .getInt(RadioService.PREF_METADATA_INTERVAL, RadioService.DEFAULT_METADATA_INTERVAL)

        requestNotificationPermission()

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
                        title = _title.value ?: getString(R.string.station_name),
                        artist = _artist.value ?: getString(R.string.radio_live),
                        albumArt = _albumArt.value,
                        streamQuality = _streamQuality.value,
                        metadataInterval = _metadataInterval.value,
                        onTogglePlay = { togglePlay() },
                        onQualityChanged = { quality -> setStreamQuality(quality) },
                        onMetadataIntervalChanged = { interval -> setMetadataInterval(interval) }
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (mediaBrowser.isConnected) {
            // Re-register callback and sync state when returning to foreground
            mediaController?.let { controller ->
                controller.registerCallback(controllerCallback)
                _playbackState.value = controller.playbackState?.state
                    ?: PlaybackStateCompat.STATE_NONE
                syncMetadata(controller.metadata)
            }
        } else {
            mediaBrowser.connect()
        }
    }

    override fun onStop() {
        mediaController?.unregisterCallback(controllerCallback)
        super.onStop()
    }

    override fun onDestroy() {
        MediaControllerCompat.setMediaController(this, null)
        if (mediaBrowser.isConnected) {
            mediaBrowser.disconnect()
        }
        super.onDestroy()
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
        _title.value = metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
        _artist.value = metadata?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST)
        _albumArt.value =
            metadata?.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
            }
        }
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

    private fun setStreamQuality(quality: String) {
        getSharedPreferences(RadioService.PREFS_NAME, MODE_PRIVATE).edit {
            putString(RadioService.PREF_STREAM_QUALITY, quality)
        }
        _streamQuality.value = quality

        // If currently playing, restart with the new quality
        val controller = mediaController ?: return
        val state = controller.playbackState?.state
        if (state == PlaybackStateCompat.STATE_PLAYING || state == PlaybackStateCompat.STATE_BUFFERING) {
            controller.transportControls.stop()
            controller.transportControls.play()
        }
    }

    private fun setMetadataInterval(seconds: Int) {
        getSharedPreferences(RadioService.PREFS_NAME, MODE_PRIVATE).edit {
            putInt(RadioService.PREF_METADATA_INTERVAL, seconds)
        }
        _metadataInterval.value = seconds
    }
}

@Composable
fun RadioScreen(
    modifier: Modifier = Modifier,
    playbackState: Int,
    title: String,
    artist: String,
    albumArt: Bitmap?,
    streamQuality: String,
    metadataInterval: Int,
    onTogglePlay: () -> Unit,
    onQualityChanged: (String) -> Unit,
    onMetadataIntervalChanged: (Int) -> Unit
) {
    val isPlaying = playbackState == PlaybackStateCompat.STATE_PLAYING
    val isBuffering = playbackState == PlaybackStateCompat.STATE_BUFFERING
    var showSettingsDialog by remember { mutableStateOf(false) }

    if (showSettingsDialog) {
        SettingsDialog(
            currentQuality = streamQuality,
            currentInterval = metadataInterval,
            onQualitySelect = { quality ->
                onQualityChanged(quality)
            },
            onIntervalChanged = onMetadataIntervalChanged,
            onDismiss = { showSettingsDialog = false }
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Settings icon top-right
        IconButton(
            onClick = { showSettingsDialog = true },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Settings,
                contentDescription = stringResource(R.string.settings),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Column(
            modifier = Modifier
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
                        contentDescription = stringResource(R.string.album_art),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Image(
                        painter = painterResource(R.drawable.antyradio),
                        contentDescription = stringResource(R.string.station_name),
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
                                text = stringResource(R.string.status_live),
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
                                stringResource(R.string.status_connecting),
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
                        contentDescription = if (isPlaying) stringResource(R.string.action_stop)
                        else stringResource(R.string.action_play),
                        modifier = Modifier.size(40.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsDialog(
    currentQuality: String,
    currentInterval: Int,
    onQualitySelect: (String) -> Unit,
    onIntervalChanged: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    data class QualityOption(val key: String, val labelRes: Int, val descRes: Int)

    val options = listOf(
        QualityOption(RadioService.QUALITY_AAC, R.string.quality_aac_label, R.string.quality_aac_desc),
        QualityOption(RadioService.QUALITY_MP3, R.string.quality_mp3_label, R.string.quality_mp3_desc)
    )

    var sliderValue by remember { mutableStateOf(currentInterval.toFloat()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings)) },
        text = {
            Column {
                // Stream quality section
                Text(
                    text = stringResource(R.string.stream_quality_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                options.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onQualitySelect(option.key) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = currentQuality == option.key,
                            onClick = null
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = stringResource(option.labelRes),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = stringResource(option.descRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Metadata interval section
                Text(
                    text = stringResource(R.string.metadata_interval_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.metadata_interval_desc, sliderValue.toInt()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Slider(
                    value = sliderValue,
                    onValueChange = { sliderValue = it },
                    onValueChangeFinished = { onIntervalChanged(sliderValue.toInt()) },
                    valueRange = 2f..15f,
                    steps = 12
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )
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
            streamQuality = RadioService.QUALITY_AAC,
            metadataInterval = RadioService.DEFAULT_METADATA_INTERVAL,
            onTogglePlay = {},
            onQualityChanged = {},
            onMetadataIntervalChanged = {}
        )
    }
}