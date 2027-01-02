package com.tgmedia.app.config

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgmedia.app.series.EpisodeBadge
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.ChannelState
import com.tgmedia.app.telegram.MediaItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** Pause between two label messages, so Telegram does not block a long run. */
private const val SEND_GAP_MS = 1200L

/** By season, then episode. Videos without a number keep their order, after the numbered ones. */
internal fun sortBySeasonEpisode(ids: List<Long>): List<Long> {
    val badges = SeriesRepository.badges.value
    return ids.sortedWith(
        compareBy<Long>(
            { badges[it]?.season ?: Int.MAX_VALUE },
            { badges[it]?.episode ?: Int.MAX_VALUE }
        )
    )
}

/** Picks untouched videos to add to a quality set as more qualities. */
@Composable
internal fun AddQualityDialog(onAdd: (List<Long>) -> Unit, onDismiss: () -> Unit) {
    val state by ChannelRepository.state.collectAsState()
    val series by SeriesRepository.series.collectAsState()
    var picked by remember { mutableStateOf(listOf<Long>()) }
    val ready = state as? ChannelState.Ready

    // So that videos uploaded after the app was opened are listed too. On the Watch page the
    // channel may not be connected yet.
    LaunchedEffect(Unit) {
        if (ready == null) ChannelRepository.connect() else ChannelRepository.refresh {}
    }

    val grouped = series.flatMap { it.episodeIds }.toHashSet()
    val sets = com.tgmedia.app.series.QualityStore.sets
    val videos = ChannelRepository.videoItems().filter { it.messageId !in sets && it.messageId !in grouped }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add quality (" + picked.size + ")") },
        text = {
            LazyColumn(modifier = Modifier.height(360.dp)) {
                if (ready == null) item(key = "wait") { Text("Loading...") }
                items(videos, key = { it.messageId }) { item ->
                    PickRow(
                        text = item.caption.ifBlank { "Video " + item.messageId },
                        order = picked.indexOf(item.messageId)
                    ) { picked = picked.toggled(item.messageId) }
                }
                if (ready != null && !ready.endReached) {
                    item(key = "more") {
                        TextButton(onClick = { ChannelRepository.loadMore() }, enabled = !ready.loadingMore) {
                            Text(if (ready.loadingMore) "Loading..." else "Load more videos")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(picked) }, enabled = picked.isNotEmpty()) { Text("Next") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Picks videos that are not in the group yet. They are returned in the order they were tapped. */
@Composable
internal fun AddEpisodesDialog(current: List<Long>, onAdd: (List<Long>) -> Unit, onDismiss: () -> Unit) {
    val state by ChannelRepository.state.collectAsState()
    var picked by remember { mutableStateOf(listOf<Long>()) }
    val ready = state as? ChannelState.Ready

    // Only videos with a quality that are in no group yet.
    val series by SeriesRepository.series.collectAsState()
    val sets = com.tgmedia.app.series.QualityStore.sets
    val free = remember(sets, series, current) {
        val used = current.toHashSet()
        series.forEach { used.addAll(it.episodeIds) }
        sets.keys.filter { it !in used }.sortedDescending()
    }
    var videos by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    LaunchedEffect(free) { ChannelRepository.fetchByIds(free) { videos = it } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add episodes (" + picked.size + ")") },
        text = {
            Column {
                Text("Tap videos in episode order.", style = MaterialTheme.typography.bodySmall)
                if (ready == null) {
                    Text("The video list is not loaded yet. Check your connection.")
                }
                LazyColumn(modifier = Modifier.height(360.dp)) {
                    items(videos, key = { it.messageId }) { item ->
                        PickRow(
                            text = item.caption.ifBlank { "Video " + item.messageId },
                            order = picked.indexOf(item.messageId)
                        ) { picked = picked.toggled(item.messageId) }
                    }
                    if (free.isEmpty()) {
                        item(key = "none") { Text("Nothing in the Quality tab to add.") }
                    }
                }
            }
        },
        confirmButton = {
            // With nothing picked, the group's own episodes can still be arranged.
            TextButton(onClick = { onAdd(picked) }) { Text("Next") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Gives many episodes a season number and running episode numbers, in the order they were tapped. */
@Composable
internal fun BulkLabelDialog(episodeIds: List<Long>, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val badges by SeriesRepository.badges.collectAsState()
    var items by remember { mutableStateOf<Map<Long, MediaItem>>(emptyMap()) }
    var picked by remember { mutableStateOf(listOf<Long>()) }
    var season by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        ChannelRepository.fetchByIds(episodeIds) { list -> items = list.associateBy { it.messageId } }
    }

    fun save() {
        val s = season.toIntOrNull()
        val first = start.toIntOrNull()
        if (s == null && first == null) {
            message = "Enter a season or a starting episode number."
            return
        }
        val ids = picked
        saving = true
        scope.launch {
            var done = 0
            var problem: String? = null
            for ((i, id) in ids.withIndex()) {
                message = "Saving " + (i + 1) + " of " + ids.size + "..."
                // A field left empty keeps the number the video already has.
                val old = SeriesRepository.badges.value[id]
                val badge = EpisodeBadge(s ?: old?.season, if (first != null) first + i else old?.episode, old?.absolute)
                val result = suspendCoroutine<Pair<Boolean, String?>> { next ->
                    HomeAdmin.saveBadge(id, badge.season, badge.episode, badge.absolute) { ok, err -> next.resume(ok to err) }
                }
                if (!result.first) {
                    problem = result.second ?: "Failed to save."
                    break
                }
                SeriesRepository.setBadgeLocal(id, badge)
                done++
                if (i < ids.lastIndex) delay(SEND_GAP_MS)
            }
            saving = false
            if (done > 0) SeriesAdmin.refreshLater()
            // What is left stays selected, so Save continues from where it stopped.
            picked = ids.drop(done)
            if (first != null) start = (first + done).toString()
            message = if (problem == null) {
                "Saved " + done + " videos."
            } else {
                "Saved " + done + " of " + ids.size + ". Stopped: " + problem + " Wait a little, then Save again."
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Label episodes (" + picked.size + ")") },
        text = {
            Column {
                Row {
                    NumberField("Season", season, !saving, Modifier.weight(1f).padding(end = 4.dp)) { season = it }
                    NumberField("First episode", start, !saving, Modifier.weight(1f).padding(start = 4.dp)) { start = it }
                }
                TextButton(
                    onClick = { picked = if (picked.size == episodeIds.size) emptyList() else episodeIds },
                    enabled = !saving
                ) { Text(if (picked.size == episodeIds.size) "Clear selection" else "Select all") }
                val note = message
                if (note != null) Text(note, style = MaterialTheme.typography.bodySmall)
                LazyColumn(modifier = Modifier.height(260.dp)) {
                    items(episodeIds, key = { it }) { id ->
                        val name = items[id]?.caption?.ifBlank { null } ?: ("Video " + id)
                        val label = badges[id]?.label()
                        PickRow(
                            text = if (label != null) label + " · " + name else name,
                            order = picked.indexOf(id)
                        ) { if (!saving) picked = picked.toggled(id) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { save() }, enabled = !saving && picked.isNotEmpty()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("Close") } }
    )
}

internal fun List<Long>.toggled(id: Long): List<Long> = if (id in this) this - id else this + id

@Composable
private fun NumberField(label: String, value: String, enabled: Boolean, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(6)) },
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier
    )
}

/** [order] is the place in the selection, or -1 when not selected. */
@Composable
internal fun PickRow(text: String, order: Int, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Checkbox(checked = order >= 0, onCheckedChange = { onClick() })
        Text(
            if (order >= 0) (order + 1).toString() + ". " + text else text,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
