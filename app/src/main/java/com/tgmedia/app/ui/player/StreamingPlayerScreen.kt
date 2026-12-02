package com.tgmedia.app.ui.player

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.MediaItem as Media3Item
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.PlayerView
import com.tgmedia.app.player.TelegramDataSource

@Composable
fun StreamingPlayerScreen(
    fileId: Int,
    sizeHint: Long,
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var playbackLog by remember { mutableStateOf(listOf<String>()) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var firstReadyMs by remember { mutableStateOf(-1L) }
    val startedAt = remember { System.currentTimeMillis() }

    Column(modifier = modifier.fillMaxSize()) {
        TextButton(onClick = onBack) { Text("Back") }
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
        Text(
            "Experimental streaming test (no full download first)",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        if (playerError != null) {
            Text(playerError ?: "", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        } else {
            val exoPlayer = remember(fileId) {
                val dataSourceFactory = TelegramDataSource.Factory(fileId, sizeHint)
                val mediaSource = ProgressiveMediaSource.Factory(dataSourceFactory, DefaultExtractorsFactory())
                    .createMediaSource(Media3Item.fromUri(Uri.parse("tdlib://file/" + fileId)))
                ExoPlayer.Builder(context).build().apply {
                    addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(state: Int) {
                            val label = when (state) {
                                Player.STATE_IDLE -> "IDLE"
                                Player.STATE_BUFFERING -> "BUFFERING"
                                Player.STATE_READY -> {
                                    if (firstReadyMs < 0) firstReadyMs = System.currentTimeMillis() - startedAt
                                    "READY"
                                }
                                Player.STATE_ENDED -> "ENDED"
                                else -> "?"
                            }
                            playbackLog = (playbackLog + label).takeLast(16)
                        }
                        override fun onPlayerError(error: PlaybackException) {
                            playerError = (error.message ?: "Playback error") + " [" + error.errorCodeName + "]"
                        }
                    })
                    setMediaSource(mediaSource)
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

        if (firstReadyMs >= 0) {
            Text("Time to first READY: " + firstReadyMs + " ms", modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        Text(
            "States: " + playbackLog.joinToString(" -> "),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(16.dp)
        )
    }
}
