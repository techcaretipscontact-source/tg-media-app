package com.tgmedia.app.ui.player

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.MediaItem as Media3Item
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.tgmedia.app.player.DownloadController
import java.io.File as JFile

@Composable
fun PlayerScreen(
    fileId: Int,
    totalSizeHint: Long,
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var downloadedSize by remember { mutableStateOf(0L) }
    var totalSize by remember { mutableStateOf(totalSizeHint) }
    var completed by remember { mutableStateOf(false) }
    var localPath by remember { mutableStateOf<String?>(null) }
    var startedAt by remember { mutableStateOf(System.currentTimeMillis()) }
    var readyAt by remember { mutableStateOf(0L) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var playbackLog by remember { mutableStateOf(listOf<String>()) }

    DisposableEffect(fileId) {
        startedAt = System.currentTimeMillis()
        completed = false
        localPath = null
        val job = DownloadController.observe(fileId, scope) { file ->
            totalSize = if (file.size > 0) file.size.toLong() else file.expectedSize.toLong()
            downloadedSize = file.local.downloadedSize
            if (file.local.isDownloadingCompleted && !completed) {
                completed = true
                localPath = file.local.path
                readyAt = System.currentTimeMillis()
            }
        }
        onDispose {
            job.cancel()
            if (!completed) DownloadController.cancel(fileId)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        TextButton(onClick = onBack) { Text("Back") }
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))

        if (!completed) {
            val percent = if (totalSize > 0) (downloadedSize.toFloat() / totalSize.toFloat()) else 0f
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Downloading for playback (test build: full download, not live streaming yet)")
                LinearProgressIndicator(
                    progress = { percent.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                )
                val elapsedSec = (System.currentTimeMillis() - startedAt) / 1000.0
                val speedKb = if (elapsedSec > 0) (downloadedSize / 1024.0) / elapsedSec else 0.0
                Text("%.1f / %.1f MB  (%.0f%%)".format(downloadedSize / 1048576.0, totalSize / 1048576.0, (percent * 100).coerceIn(0f, 100f)))
                Text("Elapsed: %.1fs   Speed: %.0f KB/s".format(elapsedSec, speedKb))
            }
        } else {
            val path = localPath
            if (path == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                val startDelaySec = (readyAt - startedAt) / 1000.0
                Text("Time to ready: %.1fs".format(startDelaySec), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

                if (playerError != null) {
                    Text(playerError ?: "", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
                } else {
                    val exoPlayer = remember(path) {
                        ExoPlayer.Builder(context).build().apply {
                    addListener(object : Player.Listener {
                                override fun onPlaybackStateChanged(state: Int) {
                                    val label = when (state) {
                                        Player.STATE_IDLE -> "IDLE"
                                        Player.STATE_BUFFERING -> "BUFFERING"
                                        Player.STATE_READY -> "READY"
                                        Player.STATE_ENDED -> "ENDED"
                                        else -> "?"
                                    }
                                    playbackLog = (playbackLog + label).takeLast(12)
                                }
                                override fun onPlayerError(error: PlaybackException) {
                                    playerError = error.message ?: "Playback error"
                                }
                            })
                            setMediaItem(Media3Item.fromUri(Uri.fromFile(JFile(path))))
                            prepare()
                            playWhenReady = true
                        }
                    }
                    DisposableEffect(exoPlayer) {
                        onDispose { exoPlayer.release() }
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(240.dp),
                        factory = { ctx -> PlayerView(ctx).apply { player = exoPlayer } }
                    )
                }
                Text(
                    "States: " + playbackLog.joinToString(" -> "),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }
    }
}
