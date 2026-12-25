package com.tgmedia.app.ui.downloads

import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.downloads.displayName
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.downloads.DownloadEntry
import com.tgmedia.app.downloads.DownloadManager
import com.tgmedia.app.downloads.formatBytes
import com.tgmedia.app.downloads.groupEntries
import com.tgmedia.app.downloads.groupKeyFor
import com.tgmedia.app.downloads.toMediaItem
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.components.PosterImage
import com.tgmedia.app.ui.components.ScreenTopBar
import com.tgmedia.app.ui.components.TouchKind
import com.tgmedia.app.ui.components.glassPressable
import com.tgmedia.app.ui.components.pressable
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.ui.theme.LocalAppLook

/** The saved episodes of one group. Tapping an episode plays it from the phone. */
@Composable
fun DownloadedGroupScreen(
    groupKey: String,
    onBack: () -> Unit,
    onPlay: (items: List<MediaItem>, startIndex: Int, title: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val look = LocalAppLook.current
    val entries by DownloadManager.entries.collectAsState()
    val series by SeriesRepository.series.collectAsState()
    val badges by SeriesRepository.badges.collectAsState()
    val overrides by ConfigRepository.overrides.collectAsState()
    fun nameOf(e: DownloadEntry) = e.displayName(badges[e.messageId], overrides[e.messageId]?.title)
    val rows = groupEntries(groupKey, entries, series)
    val title = rows.firstOrNull()?.let { groupKeyFor(it, series).second } ?: "Downloads"
    // Phase 3: Delete on a saved episode now asks first; this holds which one, if any.
    var confirmDeleteFor by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(rows.isEmpty()) {
        if (rows.isEmpty()) {
            onBack()
        }
    }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        ScreenTopBar(title = title, onBack = onBack)
        Spacer(Modifier.height(12.dp))

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().rubberBand(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(rows, key = { _, e -> "r_" + e.messageId }) { index, entry ->
                EpisodeRow(entry, nameOf(entry), onDelete = { confirmDeleteFor = entry.fileId }) {
                    onPlay(rows.map { it.toMediaItem().copy(caption = nameOf(it)) }, index, title)
                }
            }
        }
    }

    val pendingDeleteId = confirmDeleteFor
    if (pendingDeleteId != null) {
        AlertDialog(
            onDismissRequest = { confirmDeleteFor = null },
            title = { Text("Delete this episode?") },
            text = { Text("The saved video will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    DownloadManager.remove(pendingDeleteId)
                    confirmDeleteFor = null
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteFor = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun EpisodeRow(entry: DownloadEntry, name: String, onDelete: () -> Unit, onPlay: () -> Unit) {
    val look = LocalAppLook.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassPressable(look.radius, TouchKind.Card, onClick = onPlay)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PosterImage(
            miniThumbnail = null,
            fileId = entry.thumbFileId,
            localPath = entry.thumbLocalPath,
            modifier = Modifier.size(width = 64.dp, height = 48.dp),
            targetPx = 240,
            corner = 8.dp
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                name,
                color = look.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (entry.sizeBytes > 0L) {
                Text(formatBytes(entry.sizeBytes), color = look.textSecondary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(40.dp)
                .pressable(onClick = onDelete)
                .clip(CircleShape)
                .background(look.text.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = look.text, modifier = Modifier.size(20.dp))
        }
    }
}
