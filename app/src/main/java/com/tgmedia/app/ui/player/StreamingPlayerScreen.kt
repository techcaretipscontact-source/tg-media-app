package com.tgmedia.app.ui.player

import android.app.Activity
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import java.io.File as JFile
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.tgmedia.app.config.ConfigRepository
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

private enum class SettingsTab { SPEED, QUALITY, AUDIO }

private fun formatTime(ms: Long): String {
    if (ms < 0) return "0:00"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
}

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
    val overrides by ConfigRepository.overrides.collectAsState()

    var playerError by remember { mutableStateOf<String?>(null) }
    var isBuffering by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var isFullscreen by remember { mutableStateOf(false) }
    var isLocked by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(1f) }
    var settingsOpen by remember { mutableStateOf(false) }
    var settingsTab by remember { mutableStateOf(SettingsTab.SPEED) }
    var controlsVisible by remember { mutableStateOf(true) }
    var brightnessHint by remember { mutableStateOf<Float?>(null) }
    var volumeHint by remember { mutableStateOf<Int?>(null) }
    var volumeAccum by remember { mutableStateOf(0f) }
    var showRewindPulse by remember { mutableStateOf(false) }
    var showForwardPulse by remember { mutableStateOf(false) }
    var isFastForward by remember { mutableStateOf(false) }

    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var bufferedMs by remember { mutableStateOf(0L) }
    var isDraggingSeek by remember { mutableStateOf(false) }
    var dragPositionMs by remember { mutableStateOf(0L) }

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
        if (!isFullscreen) isLocked = false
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
    // fix2: play straight from the saved file when we have one on disk, no TDLib round trip (works offline)
    val localFile = current.localPath?.let { p -> JFile(p).takeIf { it.exists() } }

    val exoPlayer = remember(fileId, localFile?.path) {
        ExoPlayer.Builder(context).build().apply {
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    isBuffering = state == Player.STATE_BUFFERING
                    if (state == Player.STATE_ENDED && index < items.size - 1) {
                        index += 1
                    }
                }
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }
                override fun onPlayerError(error: PlaybackException) {
                    playerError = (error.message ?: "Playback error") + " [" + error.errorCodeName + "]"
                }
            })
            if (localFile != null) {
                setMediaItem(Media3Item.fromUri(Uri.fromFile(localFile)))
            } else {
                val dataSourceFactory = TelegramDataSource.Factory(fileId, current.sizeBytes)
                val mediaSource = ProgressiveMediaSource.Factory(dataSourceFactory, DefaultExtractorsFactory())
                    .createMediaSource(Media3Item.fromUri(Uri.parse("tdlib://file/" + fileId)))
                setMediaSource(mediaSource)
            }
            val resumeAt = PlaybackPositionStore.get(current.messageId, fileId)
            if (resumeAt > 0) seekTo(resumeAt)
            prepare()
            playWhenReady = true
        }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            PlaybackPositionStore.save(current.messageId, fileId, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
            exoPlayer.release()
        }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            delay(500)
            if (!isDraggingSeek) {
                positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                durationMs = exoPlayer.duration.coerceAtLeast(0L)
            }
            bufferedMs = exoPlayer.bufferedPosition.coerceAtLeast(0L)
        }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            delay(5000)
            PlaybackPositionStore.save(current.messageId, fileId, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
        }
    }

    LaunchedEffect(speed, exoPlayer) {
        if (!isFastForward) exoPlayer.setPlaybackSpeed(speed)
    }

    LaunchedEffect(showRewindPulse) {
        if (showRewindPulse) { delay(500); showRewindPulse = false }
    }
    LaunchedEffect(showForwardPulse) {
        if (showForwardPulse) { delay(500); showForwardPulse = false }
    }

    fun seekBy(deltaMs: Long) {
        val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0L, exoPlayer.duration.coerceAtLeast(0L))
        exoPlayer.seekTo(target)
        positionMs = target
    }

    Column(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = if (isFullscreen) Modifier.fillMaxSize().background(Color.Black)
                       else Modifier.fillMaxWidth().height(240.dp).background(Color.Black)
        ) {
            if (playerError != null) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(playerError ?: "", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        playerError = null
                        isBuffering = true
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                    }) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, tint = Color.White)
                        Text(" Retry", color = Color.White)
                    }
                }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize()
                        .pointerInput(isLocked) {
                            detectTapGestures(
                                onPress = {
                                    tryAwaitRelease()
                                    if (isFastForward) {
                                        isFastForward = false
                                        exoPlayer.setPlaybackSpeed(speed)
                                    }
                                },
                                onLongPress = {
                                    if (!isLocked) {
                                        isFastForward = true
                                        exoPlayer.setPlaybackSpeed(2f)
                                    }
                                },
                                onTap = { controlsVisible = !controlsVisible },
                                onDoubleTap = { offset ->
                                    if (!isLocked) {
                                        if (offset.x < size.width / 2) {
                                            seekBy(-10_000)
                                            showRewindPulse = true
                                        } else {
                                            seekBy(10_000)
                                            showForwardPulse = true
                                        }
                                    }
                                }
                            )
                        }
                        .pointerInput(isLocked) {
                            if (!isLocked) {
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
                            }
                        },
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            useController = false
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
                    Text("Brightness " + (it * 100).toInt() + "%", color = Color.White, modifier = Modifier.align(Alignment.TopStart).padding(12.dp))
                }
                volumeHint?.let {
                    Text("Volume " + it, color = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp))
                }
                if (isFastForward) {
                    Text(
                        "2x speed",
                        color = Color.White,
                        modifier = Modifier.align(Alignment.TopCenter).padding(12.dp)
                            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = showRewindPulse,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 32.dp),
                    enter = fadeIn(), exit = fadeOut()
                ) {
                    Icon(Icons.Filled.Replay10, contentDescription = null, tint = Color.White, modifier = Modifier.size(48.dp))
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = showForwardPulse,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 32.dp),
                    enter = fadeIn(), exit = fadeOut()
                ) {
                    Icon(Icons.Filled.Forward10, contentDescription = null, tint = Color.White, modifier = Modifier.size(48.dp))
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = controlsVisible && !isLocked,
                    modifier = Modifier.fillMaxSize(),
                    enter = fadeIn(), exit = fadeOut()
                ) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f))) {
                        Row(
                            modifier = Modifier.align(Alignment.TopStart).fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { if (isFullscreen) isFullscreen = false else onBack() }) {
                                Icon(Icons.Filled.ExpandMore, contentDescription = "Back", tint = Color.White)
                            }
                            Text(
                                (overrides[current.messageId]?.title?.takeIf { it.isNotBlank() } ?: current.caption).ifBlank { "Video" },
                                color = Color.White,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                            )
                            IconButton(onClick = { settingsOpen = true }) {
                                Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = Color.White)
                            }
                        }

                        if (isFullscreen) {
                            Row(
                                modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { isLocked = true }) {
                                    Icon(Icons.Filled.LockOpen, contentDescription = "Lock", tint = Color.White)
                                }
                                Text("Tap to Lock", color = Color.White, style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(32.dp)
                        ) {
                            if (isFullscreen) {
                                IconButton(onClick = { seekBy(-10_000); showRewindPulse = true }) {
                                    Icon(Icons.Filled.Replay10, contentDescription = "Rewind 10s", tint = Color.White, modifier = Modifier.size(36.dp))
                                }
                            }
                            IconButton(
                                onClick = { if (isPlaying) exoPlayer.pause() else exoPlayer.play() },
                                modifier = Modifier.size(56.dp)
                            ) {
                                Icon(
                                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = "Play/Pause",
                                    tint = Color.White,
                                    modifier = Modifier.size(48.dp)
                                )
                            }
                            if (isFullscreen) {
                                IconButton(onClick = { seekBy(10_000); showForwardPulse = true }) {
                                    Icon(Icons.Filled.Forward10, contentDescription = "Forward 10s", tint = Color.White, modifier = Modifier.size(36.dp))
                                }
                            }
                        }

                        Column(
                            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            val shownPos = if (isDraggingSeek) dragPositionMs else positionMs
                            val durSafe = durationMs.coerceAtLeast(1L)
                            SeekBar(
                                playedFraction = (shownPos.toFloat() / durSafe.toFloat()).coerceIn(0f, 1f),
                                bufferedFraction = (bufferedMs.toFloat() / durSafe.toFloat()).coerceIn(0f, 1f),
                                onSeekStart = { isDraggingSeek = true },
                                onSeekChange = { f -> dragPositionMs = (f * durSafe).toLong() },
                                onSeekFinished = { f ->
                                    val target = (f * durSafe).toLong()
                                    exoPlayer.seekTo(target)
                                    positionMs = target
                                    isDraggingSeek = false
                                },
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(formatTime(shownPos), color = Color.White, style = MaterialTheme.typography.labelSmall)
                                if (isFullscreen) {
                                    TextButton(onClick = { settingsOpen = true }) {
                                        Text(speed.toString() + "x", color = Color.White)
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(formatTime(durationMs), color = Color.White, style = MaterialTheme.typography.labelSmall)
                                    Spacer(Modifier.size(8.dp))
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
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = isLocked,
                    modifier = Modifier.align(Alignment.CenterStart).padding(20.dp),
                    enter = fadeIn(), exit = fadeOut()
                ) {
                    IconButton(onClick = { isLocked = false }) {
                        Icon(Icons.Filled.Lock, contentDescription = "Unlock", tint = Color.White)
                    }
                }

                if (settingsOpen) {
                    Box(
                        modifier = Modifier.fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.5f))
                            .clickable { settingsOpen = false }
                    ) {
                        Column(
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                .background(Color(0xFF1C1C1E))
                                .clickable(enabled = true) { }
                                .padding(16.dp)
                        ) {
                            Text("Settings", color = Color.White, style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                                Text(
                                    "Speed",
                                    color = if (settingsTab == SettingsTab.SPEED) Color.White else Color.Gray,
                                    modifier = Modifier.clickable { settingsTab = SettingsTab.SPEED }
                                )
                                Text(
                                    "Quality",
                                    color = if (settingsTab == SettingsTab.QUALITY) Color.White else Color.Gray,
                                    modifier = Modifier.clickable { settingsTab = SettingsTab.QUALITY }
                                )
                                Text(
                                    "Audio",
                                    color = if (settingsTab == SettingsTab.AUDIO) Color.White else Color.Gray,
                                    modifier = Modifier.clickable { settingsTab = SettingsTab.AUDIO }
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            when (settingsTab) {
                                SettingsTab.SPEED -> Column {
                                    SPEEDS.forEach { sp ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth()
                                                .clickable { speed = sp; isFastForward = false; exoPlayer.setPlaybackSpeed(sp) }
                                                .padding(vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(sp.toString() + "x", color = Color.White)
                                            if (sp == speed) Text("✓", color = Color.White)
                                        }
                                    }
                                }
                                SettingsTab.QUALITY -> Text(
                                    "Coming soon",
                                    color = Color.Gray,
                                    modifier = Modifier.padding(vertical = 24.dp)
                                )
                                SettingsTab.AUDIO -> Text(
                                    "Coming soon",
                                    color = Color.Gray,
                                    modifier = Modifier.padding(vertical = 24.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!isFullscreen) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) { Text("Back") }
                Row {
                    IconButton(onClick = { index = (index - 1).coerceAtLeast(0) }, enabled = index > 0) {
                        Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous")
                    }
                    IconButton(onClick = { index = (index + 1).coerceAtMost(items.size - 1) }, enabled = index < items.size - 1) {
                        Icon(Icons.Filled.SkipNext, contentDescription = "Next")
                    }
                }
            }
            Text(
                "Episode " + (index + 1) + " of " + items.size,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
    }
}

@Composable
private fun SeekBar(
    playedFraction: Float,
    bufferedFraction: Float,
    onSeekStart: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinished: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(24.dp)
            .pointerInput(Unit) {
                var lastFrac = playedFraction
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        lastFrac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeekStart()
                        onSeekChange(lastFrac)
                    },
                    onDragEnd = { onSeekFinished(lastFrac) },
                    onDragCancel = { },
                    onHorizontalDrag = { change, _ ->
                        lastFrac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeekChange(lastFrac)
                    }
                )
            }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { offset ->
                    val f = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onSeekStart()
                    onSeekChange(f)
                    onSeekFinished(f)
                })
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.25f))
        )
        Box(
            Modifier.fillMaxWidth(bufferedFraction.coerceIn(0f, 1f)).height(3.dp).clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.5f))
        )
        Box(Modifier.fillMaxWidth(playedFraction.coerceIn(0.0001f, 1f))) {
            Box(
                Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                    .background(Color.White)
            )
            Box(
                Modifier.align(Alignment.CenterEnd).size(12.dp).clip(CircleShape).background(Color.White)
            )
        }
    }
}
