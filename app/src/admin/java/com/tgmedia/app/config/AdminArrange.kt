package com.tgmedia.app.config

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tgmedia.app.series.EpisodeBadge
import com.tgmedia.app.series.GroupSelection
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.channel.ThumbnailImage
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Season, then episode. No season counts as season 1. Videos without an episode number go last. */
private fun keyOf(badge: EpisodeBadge?): Long {
    val episode = badge?.episode ?: return Long.MAX_VALUE
    return (badge.season ?: 1) * 10_000_000L + episode
}

private fun missingText(badges: Collection<EpisodeBadge?>): List<String> =
    badges.filterNotNull().filter { it.episode != null }
        .groupBy { it.season ?: 1 }.toSortedMap()
        .mapNotNull { (season, list) ->
            val have = list.map { it.episode!! }.toHashSet()
            val low = have.minOrNull() ?: return@mapNotNull null
            val high = have.maxOrNull() ?: return@mapNotNull null
            val missing = if (high - low < 2000) (low..high).filter { it !in have } else emptyList()
            val twice = list.size - have.size
            val parts = ArrayList<String>()
            if (missing.isNotEmpty()) {
                parts.add("Missing: " + missing.take(12).joinToString() + (if (missing.size > 12) "..." else ""))
            }
            if (twice > 0) parts.add(twice.toString() + " number used twice")
            if (parts.isEmpty()) null else "S" + season + " · " + parts.joinToString(" · ")
        }

/**
 * All episodes of a group, old and newly picked, sorted by number. Nothing is saved until Done.
 */
@Composable
internal fun ArrangeDialog(
    sid: String,
    current: List<Long>,
    added: List<Long>,
    onSaved: (List<Long>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val all = remember { (current + added).distinct() }
    val newIds = remember { added.toHashSet() - current.toHashSet() }
    var videos by remember { mutableStateOf<Map<Long, MediaItem>>(emptyMap()) }
    var order by remember { mutableStateOf<List<Long>?>(null) }
    var numbers by remember { mutableStateOf<Map<Long, EpisodeBadge>>(emptyMap()) }
    var editing by remember { mutableStateOf<Long?>(null) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        ChannelRepository.fetchByIds(all) { list ->
            val found = list.associateBy { it.messageId }
            val known = HashMap<Long, EpisodeBadge>()
            // A number saved by the admin wins over the one in the caption.
            all.forEach { id ->
                (SeriesRepository.badges.value[id] ?: found[id]?.number)?.let { known[id] = it }
            }
            videos = found
            numbers = known
            order = all.sortedBy { keyOf(known[it]) }
        }
    }

    fun done(ids: List<Long>) {
        saving = true
        message = "Saving..."
        MainScope().launch {
            val changed = ids.mapNotNull { id ->
                val badge = numbers[id]
                if (badge == null || badge == SeriesRepository.badges.value[id]) null else id to badge
            }
            var problem: String? = null
            for (chunk in changed.chunked(100)) {
                val list = JSONArray()
                chunk.forEach { (id, b) ->
                    list.put(JSONArray().put(id).put(b.season ?: 0).put(b.episode ?: 0).put(b.absolute ?: 0))
                }
                val text = JSONObject().put("type", "badges").put("list", list).toString()
                problem = suspendCoroutine<String?> { next ->
                    SeriesAdmin.sendText(text) { ok, err -> next.resume(if (ok) null else err ?: "Failed to save.") }
                }
                if (problem != null) break
                chunk.forEach { (id, b) -> SeriesRepository.setBadgeLocal(id, b) }
                delay(1200)
            }
            // Read again here, so an episode added meanwhile is not lost.
            val group = SeriesRepository.series.value.firstOrNull { it.id == sid }
            if (problem == null && group == null) problem = "This group was not found. Tap Refresh."
            if (problem != null || group == null) {
                saving = false
                message = problem ?: "Failed to save."
                return@launch
            }
            val eps = ids + group.episodeIds.filter { it !in all }
            SeriesAdmin.save(sid, group.title, group.kind, eps, null) { ok, err ->
                MainScope().launch {
                    saving = false
                    if (ok) {
                        SeriesRepository.upsertLocal(group.copy(episodeIds = eps))
                        GroupSelection.cancel()
                        SeriesAdmin.refreshLater()
                        QualityAdmin.toast(context, "Saved " + group.title)
                        onSaved(eps)
                    } else {
                        message = err ?: "Failed to save."
                    }
                }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val height = (LocalConfiguration.current.screenHeightDp * 0.85f).dp
        Surface(modifier = Modifier.fillMaxWidth().height(height)) {
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                val list = order
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
                    Text("Arrange", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { list?.let { done(it) } }, enabled = !saving && list != null) { Text("Done") }
                }
                if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
                if (list == null) {
                    Text("Loading...")
                } else {
                    missingText(list.map { numbers[it] }).forEach {
                        Text("⚠ " + it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        itemsIndexed(list, key = { _, id -> id }) { index, id ->
                            val video = videos[id]
                            val title = ConfigRepository.overrides.value[id]?.title?.takeIf { it.isNotBlank() }
                                ?: video?.caption?.ifBlank { null } ?: ("Video " + id)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable(enabled = !saving) { editing = id }
                                    .padding(vertical = 6.dp)
                            ) {
                                ThumbnailImage(video?.miniThumbnail, video?.thumbnailFileId ?: 0)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        (numbers[id]?.label() ?: "No number") + (if (id in newIds) "  · NEW" else ""),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        title,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Column {
                                    TextButton(
                                        onClick = { order = list.swapped(index, index - 1) },
                                        enabled = !saving && index > 0
                                    ) { Text("↑") }
                                    TextButton(
                                        onClick = { order = list.swapped(index, index + 1) },
                                        enabled = !saving && index < list.lastIndex
                                    ) { Text("↓") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val one = editing
    if (one != null) {
        val old = numbers[one]
        var season by remember(one) { mutableStateOf(old?.season?.toString() ?: "") }
        var episode by remember(one) { mutableStateOf(old?.episode?.toString() ?: "") }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(old?.label() ?: "Set number") },
            text = {
                Column {
                    OutlinedTextField(
                        value = season,
                        onValueChange = { v -> season = v.filter { it.isDigit() }.take(4) },
                        label = { Text("Season") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = episode,
                        onValueChange = { v -> episode = v.filter { it.isDigit() }.take(6) },
                        label = { Text("Episode") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val badge = EpisodeBadge(season.toIntOrNull(), episode.toIntOrNull(), old?.absolute)
                    numbers = numbers + (one to badge)
                    // Only this video moves, so the order set by hand stays for the others.
                    val rest = order.orEmpty() - one
                    val at = rest.indexOfFirst { keyOf(numbers[it]) > keyOf(badge) }
                    order = rest.toMutableList().apply { add(if (at < 0) size else at, one) }
                    editing = null
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } }
        )
    }
}

private fun List<Long>.swapped(a: Int, b: Int): List<Long> =
    toMutableList().also { it[a] = this[b]; it[b] = this[a] }
