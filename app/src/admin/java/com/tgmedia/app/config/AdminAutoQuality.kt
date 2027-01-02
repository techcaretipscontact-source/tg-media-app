package com.tgmedia.app.config

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tgmedia.app.series.GroupKind
import com.tgmedia.app.series.GroupSelection
import com.tgmedia.app.series.QualityStore
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Where the sorted episodes go. */
private const val NO_GROUP = ""
private const val NEW_GROUP = "new"

private class Sorted(val episodes: List<DraftEpisode>, val duplicates: List<Long>, val unread: List<String>)

/** The episodes a saved group already has, with their qualities and numbers. */
private fun episodesOf(group: SeriesGroup): List<DraftEpisode> = group.episodeIds.map { id ->
    val main = QualityStore.mainOf(id)
    val badge = SeriesRepository.badges.value[main]
    val list = QualityStore.sets[main]?.map { DraftQuality(it.messageId, it.label, it.height) }.orEmpty()
    DraftEpisode(main, badge?.season, badge?.episode, badge?.absolute, list, "Video " + main)
}

/** Splits the picked videos by season and episode. A quality already present is a duplicate. */
private fun sortPicked(videos: List<Video>, have: List<DraftEpisode>, sizes: Map<Long, Long>): Sorted {
    val out = ArrayList<DraftEpisode>()
    val duplicates = ArrayList<Long>()
    val readable = videos.filter { it.parsed?.episode != null }
    val byNumber = readable.groupBy { it.parsed!!.season to it.parsed.episode }
    for ((number, posts) in byNumber) {
        val before = have.firstOrNull { it.season == number.first && it.episode == number.second }
        val list = ArrayList(before?.qualities.orEmpty())
        duplicates.addAll(addQualities(list, posts, sizes))
        if (list.size == before?.qualities?.size) continue
        val main = before?.main
            ?: (list.firstOrNull { it.height == 720 } ?: list.maxByOrNull { it.height })!!.id
        out.add(
            before?.copy(qualities = list) ?: DraftEpisode(
                main, number.first, number.second,
                posts.firstNotNullOfOrNull { it.parsed!!.absolute }, list, "Video " + main
            )
        )
    }
    return Sorted(sortEpisodes(out), duplicates, videos.filter { it.parsed?.episode == null }.map { it.title })
}

/** Sorts the picked videos into episodes with qualities, shows the result, then saves. */
@Composable
internal fun AutoQualityDialog(ids: List<Long>, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var videos by remember { mutableStateOf<List<Video>?>(null) }
    var message by remember { mutableStateOf("Reading videos...") }
    var busy by remember { mutableStateOf(true) }
    var target by remember { mutableStateOf(NO_GROUP) }
    var name by remember { mutableStateOf("") }

    var sizes by remember { mutableStateOf<Map<Long, Long>>(emptyMap()) }

    LaunchedEffect(ids) {
        val all = loadAllVideos { message = "Reading videos... " + it }
        sizes = all?.associate { it.id to it.size }.orEmpty()
        videos = all?.filter { it.id in ids }
        message = if (all == null) "Could not read the videos. Close and try again." else ""
        busy = false
    }

    val groups = SeriesRepository.series.value
    val group = groups.firstOrNull { it.id == target }
    val have = group?.let { episodesOf(it) }.orEmpty()
    val sorted = videos?.let { sortPicked(it, have, sizes) }

    fun save() {
        val result = sorted ?: return
        busy = true
        scope.launch {
            var problem: String? = null
            if (result.episodes.isNotEmpty()) {
                var episodes = have
                result.episodes.forEach { episodes = addEpisode(episodes, it) }
                val draftGroup = if (group != null) {
                    DraftGroup(
                        group.id, group.title, group.kind, episodes, isNew = false, dirty = true,
                        coverFileId = group.coverFileId, baseName = group.title, baseEpisodes = group.episodeIds
                    )
                } else {
                    DraftGroup(
                        java.lang.Long.toString(System.currentTimeMillis(), 36), name.trim().ifEmpty { "Videos" },
                        GroupKind.SERIES, episodes, isNew = true, dirty = true
                    )
                }
                problem = saveGroup(
                    Draft(listOf(draftGroup), ""), draftGroup.sid, {}, linksOnly = target == NO_GROUP
                ) { message = it }
            }
            if (problem == null && result.duplicates.isNotEmpty()) {
                message = "Hiding duplicates..."
                problem = send(JSONObject().put("type", "hidden").put("ids", JSONArray(result.duplicates)))
                if (problem == null) SeriesRepository.hideLocal(result.duplicates)
            }
            SeriesAdmin.refreshLater()
            busy = false
            if (problem == null) {
                GroupSelection.cancel()
                onDismiss()
            } else {
                message = "Stopped: " + problem
            }
        }
    }

    val ready = sorted != null && (sorted.episodes.isNotEmpty() || sorted.duplicates.isNotEmpty()) &&
        (target != NEW_GROUP || name.isNotBlank())
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Auto quality") },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (message.isNotEmpty()) Text(message)
                if (sorted != null) {
                    Text("Pick videos of one show only.", style = MaterialTheme.typography.bodySmall)
                    sorted.episodes.forEach { ep ->
                        Text(ep.name() + " : " + ep.qualities.sortedBy { it.height }.joinToString { it.label })
                    }
                    if (sorted.duplicates.isNotEmpty()) Text("Duplicates to hide: " + sorted.duplicates.size)
                    if (sorted.unread.isNotEmpty()) {
                        Text("No episode number: " + sorted.unread.size)
                        sorted.unread.take(5).forEach { Text("- " + it, style = MaterialTheme.typography.bodySmall) }
                    }
                    Text("Main group", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                    Choice("No main group", target == NO_GROUP, !busy) { target = NO_GROUP }
                    Choice("New group", target == NEW_GROUP, !busy) { target = NEW_GROUP }
                    if (target == NEW_GROUP) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("Show name") },
                            singleLine = true,
                            enabled = !busy
                        )
                    }
                    groups.forEach { g -> Choice(g.title, target == g.id, !busy) { target = g.id } }
                }
            }
        },
        confirmButton = { TextButton(onClick = { save() }, enabled = !busy && ready) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } }
    )
}

@Composable
private fun Choice(label: String, on: Boolean, enabled: Boolean, onPick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onPick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = on, onClick = onPick, enabled = enabled)
        Text(label)
    }
}
