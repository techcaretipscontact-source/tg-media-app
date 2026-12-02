package com.tgmedia.app.ui.player

import android.app.Activity
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.MediaItem as Media3Item
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.PlayerView
import com.tgmedia.app.player.PlaybackPositionStore
import com.tgmedia.app.player.TelegramDataSource
import com.tgmedia.app.telegram.MediaItem
import kotlinx.coroutines.delay

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

@Composable
fun StreamingPlayerScreen(
    items: List<MediaItem>,
    startIndex: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as? Activity

    var index by remember { mutableStateOf(startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))) }
    val current = items.getOrNull(index)

    var playerError by remember { mutableStateOf<String?>(null) }
    var isBuffering by remember { mutableStateOf(true) }
    var isFullscreen by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(1f) }
    var speedMenuOpen by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var brightnessHint by remember { mutableStateOf<Float?>(null) }
    var volumeHint by remember { mutableStateOf<Int?>(null) }
    var volumeAccum by remember { mutableStateOf(0f) }

    PlaybackPositionStore.init(context)

    DisposableEffect(isFullscreen, activity) {
        val win = activity?.window
        if (win != null) {
            val controller = WindowCompat.getInsetsController(win, win.decorView)
            if (isFullscreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        activity?.requestedOrientation = if (isFullscreen) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        onDispose {
            val w = activity?.window
            if (w != null) {
                WindowCompat.getInsetsController(w, w.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    if (current == null) {
        Column(modifier = modifier.fillMaxSize().padding(16.dp)) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("No video to play.")
        }
        return
    }

    val fileId = current.videoFileId

    val exoPlayer = remember(fileId) {
        val dataSourceFactory = TelegramDataSource.Factory(fileId, current.sizeBytes)
        val mediaSource = ProgressiveMediaSource.Factory(dataSourceFactory, DefaultExtractorsFactory())
            .createMediaSource(Media3Item.fromUri(Uri.parse("tdlib://file/" + fileId)))
        ExoPlayer.Builder(context).build().apply {
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    isBuffering = state == Player.STATE_BUFFERING
                    if (state == Player.STATE_ENDED) {
                        if (index < items.size - 1) {
                            index += 1
                        }
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    playerError = (error.message ?: "Playback error") + " [" + error.errorCodeName + "]"
                }
            })
            setMediaSource(mediaSource)
            val resumeAt = PlaybackPositionStore.get(fileId)
            if (resumeAt > 0) seekTo(resumeAt)
            prepare()
            playWhenReady = true
        }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            PlaybackPositionStore.save(fileId, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
            exoPlayer.release()
        }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            delay(5000)
            PlaybackPositionStore.save(fileId, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
        }
    }

    LaunchedEffect(speed, exoPlayer) {
        exoPlayer.setPlaybackSpeed(speed)
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (!isFullscreen) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) { Text("Back") }
                Text(
                    current.caption.ifBlank { "Video" },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).padding(start = 4.dp)
                )
            }
        }

        Box(
            modifier = if (isFullscreen) Modifier.fillMaxSize().background(Color.Black)
                       else Modifier.fillMaxWidth().height(240.dp).background(Color.Black)
        ) {
            if (playerError != null) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(playerError ?: "", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        playerError = null
                        isBuffering = true
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                    }) {
                        Icon(Icons.Filled.Refresh, contentDescription = null)
                        Text(" Retry")
                    }
                }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize()
                        .pointerInput(isFullscreen) {
                            detectVerticalDragGestures(
                                onVerticalDrag = { change, dragAmount ->
                                    val isLeftHalf = change.position.x < size.width / 2
                                    if (isLeftHalf) {
                                        val win = activity?.window ?: return@detectVerticalDragGestures
                                        val lp = win.attributes
                                        var b = lp.screenBrightness
                                        if (b < 0f) b = 0.5f
                                        b = (b - dragAmount / 600f).coerceIn(0.02f, 1f)
                                        lp.screenBrightness = b
                                        win.attributes = lp
                                        brightnessHint = b
                                    } else {
                                        val am = context.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
                                        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                        volumeAccum += (-dragAmount / 15f)
                                        val step = volumeAccum.toInt()
                                        if (step != 0) {
                                            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                                            val next = (cur + step).coerceIn(0, max)
                                            am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                                            volumeHint = next
                                            volumeAccum -= step
                                        }
                                    }
                                },
                                onDragEnd = {
                                    brightnessHint = null
                                    volumeHint = null
                                    volumeAccum = 0f
                                }
                            )
                        },
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            setControllerVisibilityListener(
                                PlayerView.ControllerVisibilityListener { vis ->
                                    controlsVisible = vis == View.VISIBLE
                                }
                            )
                        }
                    },
                    update = { view -> view.player = exoPlayer }
                )

                if (isBuffering) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color.White)
                    }
                }

                brightnessHint?.let {
                    Text(
                        "Brightness " + (it * 100).toInt() + "%",
                        color = Color.White,
                        modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
                    )
                }
                volumeHint?.let {
                    Text(
                        "Volume " + it,
                        color = Color.White,
                        modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                    )
                }

                if (controlsVisible) {
                    Row(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                    ) {
                        IconButton(onClick = { index = (index - 1).coerceAtLeast(0) }, enabled = index > 0) {
                            Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", tint = Color.White)
                        }
                        IconButton(onClick = { index = (index + 1).coerceAtMost(items.size - 1) }, enabled = index < items.size - 1) {
                            Icon(Icons.Filled.SkipNext, contentDescription = "Next", tint = Color.White)
                        }
                        Box {
                            IconButton(onClick = { speedMenuOpen = true }) {
                                Icon(Icons.Filled.Speed, contentDescription = "Speed", tint = Color.White)
                            }
                            DropdownMenu(expanded = speedMenuOpen, onDismissRequest = { speedMenuOpen = false }) {
                                SPEEDS.forEach { sp ->
                                    DropdownMenuItem(
                                        text = { Text(sp.toString() + "x" + if (sp == speed) "  ✓" else "") },
                                        onClick = { speed = sp; speedMenuOpen = false }
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { isFullscreen = !isFullscreen }) {
                            Icon(
                                if (isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                contentDescription = "Fullscreen",
                                tint = Color.White
                            )
                        }
                    }
                }
            }
        }

        if (!isFullscreen) {
            Text(
                "Episode " + (index + 1) + " of " + items.size,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}
