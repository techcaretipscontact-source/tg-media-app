package com.tgmedia.app.config

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tgmedia.app.series.CaptionParser
import com.tgmedia.app.series.GroupSelection
import com.tgmedia.app.series.QualityStore
import com.tgmedia.app.series.QualityVariant
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject

/** Adds episodes at the end of a saved group, and saves the numbers written in their captions. */
internal fun addToGroup(context: Context, sid: String, ids: List<Long>) {
    ChannelRepository.fetchByIds(ids) { items ->
        MainScope().launch {
            saveCaptionNumbers(context, items)
            saveGroupWith(context, sid, ids)
        }
    }
}

/** A number the admin already saved is kept. A failure here does not stop the adding. */
private suspend fun saveCaptionNumbers(context: Context, items: List<MediaItem>) {
    val found = items.mapNotNull { item ->
        val number = item.number
        if (number == null || SeriesRepository.badges.value[item.messageId] != null) null
        else item.messageId to number
    }
    for (chunk in found.chunked(100)) {
        val list = JSONArray()
        chunk.forEach { (id, b) ->
            list.put(JSONArray().put(id).put(b.season ?: 0).put(b.episode ?: 0).put(b.absolute ?: 0))
        }
        val text = JSONObject().put("type", "badges").put("list", list).toString()
        val problem = suspendCoroutine<String?> { next ->
            SeriesAdmin.sendText(text) { ok, err -> next.resume(if (ok) null else err ?: "Failed to save.") }
        }
        if (problem != null) {
            QualityAdmin.toast(context, "Episode numbers were not saved: " + problem)
            return
        }
        chunk.forEach { (id, b) -> SeriesRepository.setBadgeLocal(id, b) }
        delay(1200)
    }
}

private fun saveGroupWith(context: Context, sid: String, ids: List<Long>) {
    // Read again here, so a change made meanwhile is not lost.
    val group = SeriesRepository.series.value.firstOrNull { it.id == sid }
    if (group == null) {
        QualityAdmin.toast(context, "This group was not found. Tap Refresh.")
        return
    }
    val eps = (group.episodeIds + ids).distinct()
    SeriesAdmin.save(sid, group.title, group.kind, eps, null) { ok, err ->
        MainScope().launch {
            if (ok) {
                SeriesRepository.upsertLocal(group.copy(episodeIds = eps))
                GroupSelection.cancel()
                SeriesAdmin.refreshLater()
                QualityAdmin.toast(context, "Added to " + group.title)
            } else {
                QualityAdmin.toast(context, err ?: "Failed to save.")
            }
        }
    }
}

/**
 * Adds the selected videos to a saved group. From the Quality tab they are episodes already.
 * From All videos they become new episodes, or qualities of one episode.
 */
@Composable
internal fun AddToGroupFlow(ids: List<Long>, hasQuality: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val series by SeriesRepository.series.collectAsState()
    var sid by remember { mutableStateOf<String?>(null) }
    // 1: new episodes, 2: pick an episode, 3: qualities of that episode.
    var step by remember { mutableStateOf(0) }
    var episode by remember { mutableStateOf(0L) }
    val group = series.firstOrNull { it.id == sid }

    if (group == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Add to which group?") },
            text = {
                LazyColumn(modifier = Modifier.height(320.dp)) {
                    if (series.isEmpty()) item { Text("No main groups yet.") }
                    items(series, key = { it.id }) { g ->
                        TextButton(onClick = {
                            if (hasQuality) {
                                addToGroup(context, g.id, ids)
                                onDismiss()
                            } else {
                                sid = g.id
                            }
                        }) { Text(g.title + " (" + g.episodeIds.size + ")") }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
        )
        return
    }
    when (step) {
        0 -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(group.title) },
            text = {
                Column {
                    TextButton(onClick = { step = 1 }) { Text("New episode (" + ids.size + ")") }
                    TextButton(onClick = { step = 2 }) { Text("Quality of an existing episode") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
        )
        1 -> NewEpisodesDialog(group, ids, onDismiss)
        2 -> PickEpisodeDialog(group, onPick = { episode = it; step = 3 }, onDismiss = onDismiss)
        else -> QualityLinkDialog(ids = listOf(episode) + ids, onDismiss = onDismiss)
    }
}

@Composable
private fun PickEpisodeDialog(group: SeriesGroup, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    val badges by SeriesRepository.badges.collectAsState()
    var items by remember { mutableStateOf<Map<Long, MediaItem>>(emptyMap()) }
    LaunchedEffect(group.id) {
        ChannelRepository.fetchByIds(group.episodeIds) { list -> items = list.associateBy { it.messageId } }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Which episode?") },
        text = {
            LazyColumn(modifier = Modifier.height(360.dp)) {
                items(group.episodeIds, key = { it }) { id ->
                    val number = badges[id]?.label() ?: ("#" + (group.episodeIds.indexOf(id) + 1))
                    val name = items[id]?.caption.orEmpty()
                    val qualities = QualityStore.sets[id].orEmpty().joinToString { it.label }
                    TextButton(onClick = { onPick(id) }) {
                        Text(listOf(number, name, qualities).filter { it.isNotBlank() }.joinToString(" · "))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

private class NewEpisode(val id: Long, val caption: String, val detected: Int)

/** Each video becomes one episode. The detected quality names can be changed before saving. */
@Composable
private fun NewEpisodesDialog(group: SeriesGroup, ids: List<Long>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var rows by remember { mutableStateOf<List<NewEpisode>?>(null) }
    var labels by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(ids) {
        val chatId = ChannelRepository.currentChatId()
        TelegramAuth.request(TdApi.GetMessages(chatId, ids.toLongArray())) { r ->
            val found = (r as? TdApi.Messages)?.messages?.mapNotNull { m ->
                val content = m?.content as? TdApi.MessageVideo ?: return@mapNotNull null
                val video = content.video ?: return@mapNotNull null
                val caption = content.caption?.text ?: ""
                val detected = CaptionParser.parse(caption)?.quality
                    ?: QualityAdmin.standardSide(video.width, video.height)
                NewEpisode(m.id, caption, detected)
            }.orEmpty()
            if (found.size != ids.size) {
                error = "Select videos only, then try again."
            } else {
                labels = found.associate { it.id to it.detected.toString() + "p" }
                rows = found
            }
        }
    }

    val list = rows
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New episodes") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                val problem = error
                if (problem != null) {
                    Text(problem, color = MaterialTheme.colorScheme.error)
                } else if (list == null) {
                    Text("Loading...")
                } else {
                    list.forEach { row ->
                        Row {
                            Text(
                                row.caption.replace('\n', ' ').take(80).ifBlank { "Video " + row.id },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        OutlinedTextField(
                            value = labels[row.id] ?: "",
                            onValueChange = { v -> labels = labels + (row.id to v) },
                            label = { Text("Quality") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = list != null && list.all { !labels[it.id].isNullOrBlank() },
                onClick = {
                    val variants = list.orEmpty().map { row ->
                        val label = labels[row.id].orEmpty().trim()
                        val height = label.takeWhile { it.isDigit() }.toIntOrNull() ?: row.detected
                        QualityVariant(row.id, label, height)
                    }
                    saveNewEpisodes(context.applicationContext, group.id, ids, variants)
                    onDismiss()
                }
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Quality names first, then the group. */
private fun saveNewEpisodes(context: Context, sid: String, ids: List<Long>, variants: List<QualityVariant>) {
    MainScope().launch {
        val chunks = variants.chunked(20)
        fun send(index: Int) {
            if (index == chunks.size) {
                addToGroup(context, sid, ids)
                return
            }
            val list = JSONArray()
            chunks[index].forEach {
                val v = JSONArray().put(JSONObject().put("id", it.messageId).put("q", it.label).put("h", it.height))
                list.put(JSONObject().put("id", it.messageId).put("v", v))
            }
            SeriesAdmin.sendText(JSONObject().put("type", "qualities").put("list", list).toString()) { ok, err ->
                MainScope().launch {
                    if (ok) {
                        chunks[index].forEach { QualityStore.put(it.messageId, listOf(it)) }
                        delay(1200)
                        send(index + 1)
                    } else {
                        QualityAdmin.toast(context, err ?: "Failed to save.")
                    }
                }
            }
        }
        send(0)
    }
}

/** On a main group card: add episodes or edit the group without opening it. */
@Composable
fun AdminGroupCardActions(series: SeriesGroup) {
    val context = LocalContext.current
    var adding by remember { mutableStateOf(false) }
    var seasons by remember { mutableStateOf(false) }
    if (seasons) SeasonsDialog(series = series, onDismiss = { seasons = false })
    Row {
        TextButton(onClick = { seasons = true }) { Text("Seasons") }
        TextButton(onClick = { adding = true }) { Text("Add episodes") }
        AdminSeriesActions(series = series, onDeleted = {})
    }
    if (adding) {
        AddEpisodesDialog(
            current = series.episodeIds,
            onAdd = { new ->
                adding = false
                addToGroup(context.applicationContext, series.id, new)
            },
            onDismiss = { adding = false }
        )
    }
}
