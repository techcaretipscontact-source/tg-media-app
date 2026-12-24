package com.tgmedia.app.ui.watch

import com.tgmedia.app.ui.components.glassGloss
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tgmedia.app.downloads.DownloadManager
import com.tgmedia.app.downloads.DownloadState
import com.tgmedia.app.downloads.EnqueueResult
import com.tgmedia.app.downloads.formatBytes
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.theme.LocalAppLook
import kotlinx.coroutines.launch

/** One row's state in the sheet: whether it can be ticked, and why not when it can't. */
private sealed interface RowStatus {
    data object Selectable : RowStatus
    data class NotSaveable(val reason: String) : RowStatus
    data class AlreadyHandled(val label: String) : RowStatus
}

private data class EpisodeRow(
    val item: MediaItem,
    val label: String,
    val status: RowStatus
)

/**
 * The Download bottom sheet opened from the Watch page's Download button. Loads every episode of
 * [series] by [episodeIds] - the group's full list, not just whatever the Watch page already has on
 * screen, since that list may be filtered/partial - and lets the user tick which ones to save, then
 * enqueues them all through [DownloadManager.enqueue] on tapping Download.
 *
 * Assumption: an episode that already has a DownloadEntry in Paused or Failed state (saved earlier
 * from the Downloads tab) is shown as a normal, tickable row rather than a disabled one -
 * DownloadManager.enqueue() resumes such an entry when asked to enqueue it again, so ticking it and
 * tapping Download is the natural way to resume it from here too.
 *
 * Assumption: an episode id that still has no MediaItem after fetchByIds's retries (a message TDLib
 * never returned) is left out of the row list entirely, rather than shown as an error row - it still
 * counts towards the Total EP / Missing EP numbering below, since that only needs the episode's
 * number (badge or list position), not the loaded item itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadSheet(
    series: SeriesGroup,
    episodeIds: List<Long>,
    onDismiss: () -> Unit,
    onDownloadStarted: (Set<Long>) -> Unit
) {
    val look = LocalAppLook.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    fun dismissSheet() {
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }

    var episodes by remember(episodeIds) { mutableStateOf<List<MediaItem>?>(null) }
    LaunchedEffect(episodeIds) {
        ChannelRepository.fetchByIds(episodeIds) { list -> episodes = list }
    }

    val entries by DownloadManager.entries.collectAsState()
    val badges by SeriesRepository.badges.collectAsState()
    // Keyed by messageId; only rows that are RowStatus.Selectable ever get an entry here.
    val selected = remember(episodeIds) { mutableStateMapOf<Long, Boolean>() }

    ModalBottomSheet(
        onDismissRequest = { dismissSheet() },
        sheetState = sheetState,
        containerColor = if (look.solid) look.bg else look.bg.copy(alpha = 0.93f)
    ) {
        val loaded = episodes
        if (loaded == null) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text("Loading episodes…", color = look.textSecondary)
                Spacer(Modifier.height(24.dp))
            }
            return@ModalBottomSheet
        }

        val byId = loaded.associateBy { it.messageId }
        // Numbers for every id in the group - including one that failed to load - so Total/Missing
        // EP reflect the group's real numbering, not just what happened to load this time.
        val numberOf = episodeIds.mapIndexed { index, id -> id to (badges[id]?.episode ?: (index + 1)) }.toMap()
        val allNumbers = numberOf.values.toList()

        val rows = episodeIds.mapNotNull { id ->
            val item = byId[id] ?: return@mapNotNull null
            val number = numberOf.getValue(id)
            val existing = entries.firstOrNull { it.messageId == id }
            val status = when {
                !item.canBeSaved -> RowStatus.NotSaveable("Not available to save")
                existing != null && existing.state == DownloadState.Done -> RowStatus.AlreadyHandled("Downloaded")
                existing != null && existing.state == DownloadState.Running -> RowStatus.AlreadyHandled("Downloading")
                existing != null && existing.state == DownloadState.Queued -> RowStatus.AlreadyHandled("Queued")
                else -> RowStatus.Selectable
            }
            val label = badges[id]?.label() ?: "EP $number"
            EpisodeRow(item = item, label = label, status = status)
        }

        val totalRange = rangeLabel(allNumbers)
        val missingRange = missingLabel(allNumbers)
        val selectedRows = rows.filter { it.status == RowStatus.Selectable && selected[it.item.messageId] == true }
        val selectedSize = selectedRows.sumOf { it.item.sizeBytes }

        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = series.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = look.text,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            val summary = buildString {
                append("Total EP: ").append(totalRange ?: "-")
                append(" · Selected EP: ").append(selectedRows.size)
                if (missingRange != null) {
                    append(" · Missing EP: ").append(missingRange)
                }
            }
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = look.textSecondary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            HorizontalDivider(color = look.text.copy(alpha = 0.08f), modifier = Modifier.padding(top = 8.dp))

            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                items(rows, key = { it.item.messageId }) { row ->
                    EpisodeRowView(
                        row = row,
                        checked = selected[row.item.messageId] == true,
                        onToggle = { checkedNow -> selected[row.item.messageId] = checkedNow }
                    )
                }
            }

            HorizontalDivider(color = look.text.copy(alpha = 0.08f))

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = {
                    for (row in rows) {
                        if (row.status == RowStatus.Selectable) {
                            selected[row.item.messageId] = true
                        }
                    }
                }) {
                    Text("Select All")
                }

                val canDownload = selectedRows.isNotEmpty()
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (canDownload) look.accent else look.text.copy(alpha = 0.12f))
                        .glassGloss(999.dp)
                        .clickable(enabled = canDownload) {
                            val batch = mutableSetOf<Long>()
                            for (row in selectedRows) {
                                val result = DownloadManager.enqueue(
                                    row.item.videoFileId,
                                    row.item.sizeBytes,
                                    row.item.caption.ifBlank { row.label }
                                )
                                // NotEnoughSpace/AlreadyQueued/etc can still happen here (e.g. the
                                // combined size of a big batch outruns free space partway through);
                                // only ids that were actually Added join the batch the panel tracks.
                                if (result == EnqueueResult.Added) {
                                    batch.add(row.item.messageId)
                                }
                            }
                            if (batch.isNotEmpty()) {
                                onDownloadStarted(batch)
                            }
                            dismissSheet()
                        }
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = if (canDownload) formatBytes(selectedSize) + " Download" else "Download",
                        color = if (canDownload) look.onAccent else look.textSecondary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun EpisodeRowView(row: EpisodeRow, checked: Boolean, onToggle: (Boolean) -> Unit) {
    val look = LocalAppLook.current
    val status = row.status
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            val titleLine = row.label + (row.item.caption.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
            Text(text = titleLine, color = look.text, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            val secondLine = when (status) {
                is RowStatus.NotSaveable -> status.reason
                is RowStatus.AlreadyHandled -> status.label
                RowStatus.Selectable -> formatBytes(row.item.sizeBytes)
            }
            Text(text = secondLine, color = look.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        when (status) {
            RowStatus.Selectable -> Checkbox(
                checked = checked,
                onCheckedChange = onToggle,
                colors = CheckboxDefaults.colors(checkedColor = look.accent, checkmarkColor = look.onAccent)
            )
            is RowStatus.AlreadyHandled -> Icon(Icons.Filled.Check, contentDescription = status.label, tint = look.accent)
            is RowStatus.NotSaveable -> Unit
        }
    }
}

/** "1-13" style range over a non-empty list of episode numbers, or null if the list is empty. */
private fun rangeLabel(numbers: List<Int>): String? {
    if (numbers.isEmpty()) return null
    val lo = numbers.min()
    val hi = numbers.max()
    return if (lo == hi) lo.toString() else "$lo-$hi"
}

/** Comma-separated gaps in [numbers]' sequence (e.g. "5, 9"), or null when there are none. */
private fun missingLabel(numbers: List<Int>): String? {
    if (numbers.isEmpty()) return null
    val have = numbers.toSet()
    val lo = numbers.min()
    val hi = numbers.max()
    val gaps = (lo..hi).filter { it !in have }
    return if (gaps.isEmpty()) null else gaps.joinToString(", ")
}
