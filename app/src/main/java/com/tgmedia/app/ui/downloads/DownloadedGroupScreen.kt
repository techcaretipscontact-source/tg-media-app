package com.tgmedia.app.ui.downloads

import com.tgmedia.app.ui.components.glassSurface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import com.tgmedia.app.player.PlaybackPositionStore
import com.tgmedia.app.ui.nameLines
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
import com.tgmedia.app.ui.components.ScreenTopBar
import com.tgmedia.app.ui.components.pressable
import com.tgmedia.app.ui.components.pressableTile
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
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
    fun nameOf(e: DownloadEntry) = e.displayName(badges[e.videoId], overrides[e.videoId]?.title)
    val rows = groupEntries(groupKey, entries, series)
    val title = rows.firstOrNull()?.let { groupKeyFor(it, series).second } ?: "Downloads"
    // Phase 3: Delete on a saved episode now asks first; this holds which one, if any.
    var confirmDeleteFor by remember { mutableStateOf<Long?>(null) }

    // Multiple select: the picked episodes, by their row id.
    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<Long>()) }
    var confirmPicked by remember { mutableStateOf(false) }
    // Only rows that still exist count.
    val chosen = picked.filter { id -> rows.any { it.messageId == id } }.toSet()
    fun stopSelecting() {
        selecting = false
        picked = emptySet()
    }
    BackHandler(enabled = selecting) { stopSelecting() }

    LaunchedEffect(rows.isEmpty()) {
        if (rows.isEmpty()) {
            onBack()
        }
    }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        ScreenTopBar(title = title, onBack = onBack)
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) {
                Text(
                    chosen.size.toString() + " selected",
                    color = look.text,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
                val all = chosen.size == rows.size
                TextButton(onClick = {
                    picked = if (all) emptySet() else rows.map { it.messageId }.toSet()
                }) { Text(if (all) "Deselect All" else "Select All") }
                TextButton(enabled = chosen.isNotEmpty(), onClick = { confirmPicked = true }) { Text("Delete") }
                TextButton(onClick = { stopSelecting() }) { Text("Cancel") }
            } else {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { selecting = true }) { Text("Select") }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().rubberBand(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(rows, key = { _, e -> "r_" + e.messageId }) { index, entry ->
                EpisodeRow(
                    entry = entry,
                    name = nameOf(entry),
                    selecting = selecting,
                    selected = entry.messageId in chosen,
                    onDelete = { confirmDeleteFor = entry.messageId }
                ) {
                    if (selecting) {
                        picked = if (entry.messageId in picked) picked - entry.messageId else picked + entry.messageId
                    } else {
                        onPlay(rows.map { it.toMediaItem().copy(caption = nameOf(it)) }, index, title)
                    }
                }
            }
        }
    }

    if (confirmPicked) {
        AlertDialog(
            onDismissRequest = { confirmPicked = false },
            title = { Text("Delete " + chosen.size + " video(s)?") },
            text = { Text("The saved videos will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    DownloadManager.removeMessages(chosen)
                    confirmPicked = false
                    stopSelecting()
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmPicked = false }) { Text("Cancel") }
            }
        )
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
private fun EpisodeRow(
    entry: DownloadEntry,
    name: String,
    selecting: Boolean,
    selected: Boolean,
    onDelete: () -> Unit,
    onClick: () -> Unit
) {
    val look = LocalAppLook.current
    PlaybackPositionStore.init(LocalContext.current)
    val watched = PlaybackPositionStore.watched(entry.videoId, entry.durationSec)
    val fade = if (watched == 1f) 0.65f else 1f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressableTile(onClick = onClick)
            .clip(RoundedCornerShape(look.radius))
            // A plain fill only, with no outline. A picked row is tinted.
            .then(if (look.solid) Modifier else Modifier.glassSurface(look.radius, elevated = false))
            .background(
                when {
                    selected -> look.accent.copy(alpha = 0.18f)
                    look.solid -> look.text.copy(alpha = 0.05f)
                    else -> Color.Transparent
                }
            )
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SavedThumb(entry, watched, large = true)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f).alpha(fade)) {
            Text(
                name,
                color = look.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = nameLines(2),
                overflow = TextOverflow.Ellipsis
            )
            if (entry.sizeBytes > 0L) {
                Text(listOfNotNull(entry.quality, formatBytes(entry.sizeBytes)).joinToString(" · "), color = look.textSecondary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        if (selecting) {
            Checkbox(checked = selected, onCheckedChange = { onClick() })
        } else {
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
}
