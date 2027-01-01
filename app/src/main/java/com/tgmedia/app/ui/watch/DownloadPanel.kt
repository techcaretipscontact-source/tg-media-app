package com.tgmedia.app.ui.watch

import com.tgmedia.app.ui.components.glassGloss
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tgmedia.app.downloads.DownloadManager
import com.tgmedia.app.downloads.DownloadState
import com.tgmedia.app.downloads.formatBytes
import com.tgmedia.app.ui.theme.LocalAppLook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which messageIds were enqueued by the last tap of "Download" in [DownloadSheet], so
 * [DownloadingPanel] can show progress for just that batch. A plain in-memory singleton, as the
 * spec allows - it does not need to survive process death, only normal navigation within one
 * app session (it is NOT cleared just because the user leaves and returns to the Watch page).
 */
object DownloadBatchHolder {
    private val _batch = MutableStateFlow<Set<Long>?>(null)
    val batch: StateFlow<Set<Long>?> = _batch.asStateFlow()

    fun start(ids: Set<Long>) {
        _batch.value = ids
    }

    fun dismiss() {
        _batch.value = null
    }
}

/**
 * The small persistent panel shown after tapping Download in the sheet. Renders nothing when no
 * batch is active.
 *
 * Decision (spec left this open): the shown "<N> episodes · <size> downloading" excludes episodes
 * in the batch that have already finished (Done), so both numbers shrink as episodes complete -
 * rather than staying fixed at the original batch size.
 *
 * Auto-dismiss: once nothing in the batch is still Running/Queued (every id in it is Done, Failed,
 * or gone - "Cancel All" removes entries from DownloadManager.entries entirely, so a cancelled id
 * simply stops showing up here), the panel dismisses itself.
 */
@Composable
fun DownloadingPanel(onOpenDownloads: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalAppLook.current
    val batch by DownloadBatchHolder.batch.collectAsState()
    val activeBatch = batch ?: return

    val entries by DownloadManager.entries.collectAsState()
    val batchEntries = entries.filter { it.messageId in activeBatch }
    val pending = batchEntries.filter { it.state == DownloadState.Running || it.state == DownloadState.Queued }

    LaunchedEffect(pending.isEmpty()) {
        if (pending.isEmpty()) {
            DownloadBatchHolder.dismiss()
        }
    }

    if (pending.isEmpty()) return

    val liveSize = pending.sumOf { it.sizeBytes }

    Box(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(LocalAppLook.current.scaled(20.dp)))
                .background(if (look.solid) look.solidCard else look.solidCard.copy(alpha = 0.90f))
                .glassGloss(LocalAppLook.current.scaled(20.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { /* swallow taps on the panel itself so they don't fall through to dismiss */ }
                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${pending.size} episodes · ${formatBytes(liveSize)} downloading",
                    color = look.text,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onOpenDownloads) {
                        Text("View Download")
                    }
                    var confirmCancel by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                    TextButton(onClick = { confirmCancel = true }) {
                        Text("Cancel All Downloads")
                    }
                    if (confirmCancel) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { confirmCancel = false },
                            title = { Text("Cancel all downloads?") },
                            text = { Text("Every unfinished download in this batch will be stopped and removed. Downloaded videos stay.") },
                            confirmButton = {
                                TextButton(onClick = {
                                    confirmCancel = false
                                    for (e in pending) {
                                        DownloadManager.cancel(e.messageId)
                                    }
                                }) { Text("Confirm") }
                            },
                            dismissButton = {
                                TextButton(onClick = { confirmCancel = false }) { Text("Keep") }
                            }
                        )
                    }
                }
            }
            IconButton(onClick = { DownloadBatchHolder.dismiss() }) {
                Icon(Icons.Filled.Close, contentDescription = "Dismiss", tint = look.textSecondary)
            }
        }
    }
}
