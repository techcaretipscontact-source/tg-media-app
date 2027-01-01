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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tgmedia.app.series.EpisodeBadge
import com.tgmedia.app.series.QualityStore
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.channel.ThumbnailImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

private const val PER_MESSAGE = 100

/** "E1–E24", then what is wrong with the numbers of one season. */
private fun summaryOf(ids: List<Long>, badges: Map<Long, EpisodeBadge>): Pair<String, List<String>> {
    val numbers = ids.mapNotNull { badges[it]?.episode }
    val problems = ArrayList<String>()
    val none = ids.size - numbers.size
    if (none > 0) problems.add(none.toString() + " without an episode number")
    val low = numbers.minOrNull()
    val high = numbers.maxOrNull()
    if (low == null || high == null) return "" to problems
    val twice = numbers.groupBy { it }.filter { it.value.size > 1 }.keys.sorted()
    if (twice.isNotEmpty()) problems.add("Twice: E" + twice.take(12).joinToString())
    // A very wide range is a typing mistake, not thousands of missing episodes.
    if (high - low < 2000) {
        val have = numbers.toHashSet()
        val missing = (low..high).filter { it !in have }
        if (missing.isNotEmpty()) {
            problems.add("Missing: E" + missing.take(12).joinToString() + (if (missing.size > 12) "..." else ""))
        }
    }
    return ("E" + low + "–E" + high) to problems
}

/** Shows a group season by season, and sets or fixes the numbers. */
@Composable
internal fun SeasonsDialog(series: SeriesGroup, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val badges by SeriesRepository.badges.collectAsState()
    var videos by remember { mutableStateOf<Map<Long, MediaItem>>(emptyMap()) }
    var openSeasons by remember { mutableStateOf(setOf<Int>()) }
    // In the order they were tapped, which is the order they are numbered in.
    var picked by remember { mutableStateOf(listOf<Long>()) }
    var editing by remember { mutableStateOf<Long?>(null) }
    var setting by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(series.id) {
        ChannelRepository.fetchByIds(series.episodeIds) { list -> videos = list.associateBy { it.messageId } }
    }

    // 0 stands for "no season", shown last.
    val seasons = series.episodeIds.groupBy { badges[it]?.season ?: 0 }
        .toList().sortedBy { if (it.first == 0) Int.MAX_VALUE else it.first }

    fun save(changes: Map<Long, EpisodeBadge>) {
        saving = true
        message = "Saving..."
        scope.launch {
            var problem: String? = null
            for (chunk in changes.entries.toList().chunked(PER_MESSAGE)) {
                val list = JSONArray()
                chunk.forEach { (id, b) ->
                    list.put(JSONArray().put(id).put(b.season ?: 0).put(b.episode ?: 0).put(b.absolute ?: 0))
                }
                val text = JSONObject().put("type", "badges").put("list", list).toString()
                problem = suspendCoroutine<String?> { next ->
                    SeriesAdmin.sendText(text) { ok, err -> next.resume(if (ok) null else err ?: "Failed to save.") }
                }
                if (problem != null) break
                chunk.forEach { SeriesRepository.setBadgeLocal(it.key, it.value) }
                delay(1200)
            }
            SeriesAdmin.refreshLater()
            saving = false
            message = problem ?: "Saved."
            if (problem == null) picked = emptyList()
        }
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val height = (LocalConfiguration.current.screenHeightDp * 0.85f).dp
        Surface(modifier = Modifier.fillMaxWidth().height(height)) {
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss, enabled = !saving) { Text("Close") }
                    Text(
                        series.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = { setting = true },
                    enabled = !saving && picked.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Set season (" + picked.size + ")") }

                LazyColumn(modifier = Modifier.weight(1f)) {
                    seasons.forEach { (season, ids) ->
                        val sorted = ids.sortedBy { badges[it]?.episode ?: Int.MAX_VALUE }
                        val (range, problems) = summaryOf(ids, badges)
                        val open = season in openSeasons
                        item(key = "season_" + season) {
                            Column(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    openSeasons = if (open) openSeasons - season else openSeasons + season
                                }.padding(vertical = 10.dp)
                            ) {
                                val name = if (season == 0) "No season" else "Season " + season
                                Text(
                                    (if (open) "▾ " else "▸ ") + name + " · " + ids.size + " episodes " + range +
                                        (if (problems.isEmpty() && season != 0) "  ✓" else ""),
                                    fontWeight = FontWeight.Bold
                                )
                                problems.forEach {
                                    Text("⚠ " + it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        if (open) {
                            item(key = "all_" + season) {
                                val all = sorted.all { it in picked }
                                TextButton(
                                    onClick = { picked = if (all) picked - sorted.toSet() else picked + sorted.filter { it !in picked } },
                                    enabled = !saving
                                ) { Text(if (all) "Clear selection" else "Select all") }
                            }
                            items(sorted, key = { it }) { id ->
                                val video = videos[id]
                                val order = picked.indexOf(id)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable(enabled = !saving) { editing = id }
                                        .padding(vertical = 6.dp)
                                ) {
                                    Checkbox(
                                        checked = order >= 0,
                                        onCheckedChange = { picked = picked.toggled(id) },
                                        enabled = !saving
                                    )
                                    ThumbnailImage(video?.miniThumbnail, video?.thumbnailFileId ?: 0)
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        val label = badges[id]?.label() ?: "No number"
                                        Text(if (order >= 0) (order + 1).toString() + ". " + label else label)
                                        Text(video?.caption.orEmpty(), style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                        Text(
                                            QualityStore.sets[id].orEmpty().joinToString { it.label },
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (setting) {
        NumberDialog(
            title = "Set season",
            episodeLabel = "First episode (empty = keep)",
            initialSeason = "",
            initialEpisode = "",
            onSave = { season, first ->
                setting = false
                save(picked.mapIndexed { i, id ->
                    val old = badges[id]
                    id to EpisodeBadge(season ?: old?.season, if (first != null) first + i else old?.episode, old?.absolute)
                }.toMap())
            },
            onDismiss = { setting = false }
        )
    }
    val one = editing
    if (one != null) {
        val old = badges[one]
        NumberDialog(
            title = old?.label() ?: "Set number",
            episodeLabel = "Episode",
            initialSeason = old?.season?.toString() ?: "",
            initialEpisode = old?.episode?.toString() ?: "",
            onSave = { season, episode ->
                editing = null
                save(mapOf(one to EpisodeBadge(season, episode, old?.absolute)))
            },
            onDismiss = { editing = null }
        )
    }
}

@Composable
private fun NumberDialog(
    title: String,
    episodeLabel: String,
    initialSeason: String,
    initialEpisode: String,
    onSave: (Int?, Int?) -> Unit,
    onDismiss: () -> Unit
) {
    var season by remember { mutableStateOf(initialSeason) }
    var episode by remember { mutableStateOf(initialEpisode) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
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
                    label = { Text(episodeLabel) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(season.toIntOrNull(), episode.toIntOrNull()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
