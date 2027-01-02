package com.tgmedia.app.config

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tgmedia.app.series.GroupKind
import com.tgmedia.app.series.GroupSelection
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.ui.components.SegmentedControl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_EPISODES = 3000

/** Ids per message. A longer list is split, because one message holds about 4000 characters. */
private const val EPS_PER_MESSAGE = 200

/** Top bar button: starts or cancels picking videos for a new group. */
@Composable
fun AdminGroupButton() {
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    val active by GroupSelection.active.collectAsState()
    val tab by GroupSelection.tab.collectAsState()
    var auto by remember { mutableStateOf(false) }
    if (!isAdmin) return
    if (auto) AutoOrganizeDialog(onDismiss = { auto = false })
    if (!active) {
        TextButton(onClick = { auto = true }) { Text("Auto") }
    }
    // Main groups are opened, not picked.
    if (tab != 2) {
        TextButton(onClick = { if (active) GroupSelection.cancel() else GroupSelection.start() }) {
            Text(if (active) "Cancel" else "Select")
        }
    }
}

/** On a quality card: rename, remove or unlink the qualities. */
@Composable
fun AdminQualityButton(main: Long) {
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var linking by remember { mutableStateOf<List<Long>?>(null) }
    if (main in com.tgmedia.app.series.QualityStore.sets) {
        TextButton(onClick = { open = true }) { Text("Qualities") }
    }
    TextButton(onClick = { adding = true }) { Text("Add") }
    if (open) QualityDialog(main = main, onDismiss = { open = false })
    if (adding) {
        AddQualityDialog(
            onAdd = { new ->
                adding = false
                // The set's main video goes first, so its names are kept.
                linking = listOf(main) + new
            },
            onDismiss = { adding = false }
        )
    }
    val picked = linking
    if (picked != null) QualityLinkDialog(ids = picked, onDismiss = { linking = null })
}

/** Bottom bar shown while picking videos. */
@Composable
fun AdminGroupBar() {
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    val active by GroupSelection.active.collectAsState()
    val selected by GroupSelection.selected.collectAsState()
    val tab by GroupSelection.tab.collectAsState()
    var dialog by remember { mutableStateOf(false) }
    var linking by remember { mutableStateOf<List<Long>?>(null) }
    var joining by remember { mutableStateOf<List<Long>?>(null) }
    var sorting by remember { mutableStateOf<List<Long>?>(null) }
    val arrange = ArrangeRequest.pending
    if (isAdmin && arrange != null) {
        val group = SeriesRepository.series.collectAsState().value.firstOrNull { it.id == arrange.first }
        if (group != null) {
            ArrangeDialog(
                sid = group.id,
                current = remember(arrange) { group.episodeIds },
                added = arrange.second,
                onSaved = { ArrangeRequest.pending = null },
                onDismiss = { ArrangeRequest.pending = null }
            )
        }
    }
    if (!isAdmin || !active) return

    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                selected.size.toString() + " selected",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { joining = selected }, enabled = selected.isNotEmpty()) {
                Text("Add to group")
            }
            // All videos: give a quality first. Quality tab: make the main group.
            if (tab == 1) {
                Button(onClick = { dialog = true }, enabled = selected.isNotEmpty()) {
                    Text("Main group")
                }
            } else {
                TextButton(onClick = { sorting = selected }, enabled = selected.isNotEmpty()) {
                    Text("Auto")
                }
                Button(onClick = { linking = selected }, enabled = selected.isNotEmpty()) {
                    Text("Quality")
                }
            }
        }
    }
    val picked = linking
    if (picked != null) {
        QualityLinkDialog(ids = picked, onDismiss = { linking = null })
    }
    val sort = sorting
    if (sort != null) {
        AutoQualityDialog(ids = sort, onDismiss = { sorting = null })
    }
    val adding = joining
    if (adding != null) {
        AddToGroupFlow(ids = adding, hasQuality = tab == 1, onDismiss = { joining = null })
    }
    if (dialog) {
        GroupDialog(
            sid = null,
            initialTitle = "",
            initialKind = GroupKind.SERIES,
            episodeIds = selected,
            existingCoverFileId = 0,
            onDismiss = { dialog = false },
            onSaved = {
                dialog = false
                GroupSelection.cancel()
            },
            onDeleted = null
        )
    }
}

/** Shown on the group page: edit name or cover, or delete the group. */
@Composable
fun AdminSeriesActions(series: SeriesGroup, onDeleted: () -> Unit) {
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    var open by remember { mutableStateOf(false) }
    if (!isAdmin) return

    TextButton(onClick = { open = true }) {
        Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Edit group")
    }
    if (open) {
        GroupDialog(
            sid = series.id,
            initialTitle = series.title,
            initialKind = series.kind,
            episodeIds = series.episodeIds,
            existingCoverFileId = series.coverFileId,
            onDismiss = { open = false },
            onSaved = { open = false },
            onDeleted = {
                open = false
                onDeleted()
            }
        )
    }
}

@Composable
private fun GroupDialog(
    sid: String?,
    initialTitle: String,
    initialKind: String,
    episodeIds: List<Long>,
    existingCoverFileId: Int,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    onDeleted: (() -> Unit)?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var title by remember { mutableStateOf(initialTitle) }
    var kind by remember { mutableStateOf(GroupKind.normalize(initialKind)) }
    var coverPath by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var eps by remember { mutableStateOf(episodeIds) }
    var adding by remember { mutableStateOf(false) }
    var arranging by remember { mutableStateOf<List<Long>?>(null) }
    var labelling by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                error = null
                val path = withContext(Dispatchers.IO) { prepareImage(context, uri) }
                if (path != null) {
                    coverPath = path
                } else {
                    error = "Could not read the selected image."
                }
            }
        }
    }

    fun save() {
        val t = title.trim()
        if (t.isEmpty()) {
            error = "Enter a group name."
            return
        }
        if (eps.size > MAX_EPISODES) {
            error = "Too many episodes (max " + MAX_EPISODES + ")."
            return
        }
        saving = true
        error = null
        val finalSid = sid ?: java.lang.Long.toString(System.currentTimeMillis(), 36)
        SeriesAdmin.save(finalSid, t, kind, eps, coverPath) { ok, err ->
            scope.launch {
                saving = false
                if (ok) {
                    SeriesRepository.upsertLocal(SeriesGroup(finalSid, t, existingCoverFileId, eps, kind))
                    SeriesAdmin.refreshLater()
                    onSaved()
                } else {
                    error = err ?: "Failed to save."
                }
            }
        }
    }

    fun delete() {
        val id = sid ?: return
        saving = true
        error = null
        SeriesAdmin.delete(id) { ok, err ->
            scope.launch {
                saving = false
                if (ok) {
                    SeriesRepository.removeLocal(id)
                    SeriesAdmin.refreshLater()
                    val cb = onDeleted
                    if (cb != null) cb() else onSaved()
                } else {
                    error = err ?: "Failed to delete."
                }
            }
        }
    }

    if (adding) {
        AddEpisodesDialog(
            current = eps,
            onAdd = { new ->
                arranging = new
                adding = false
            },
            onDismiss = { adding = false }
        )
    }
    val arrangeNew = arranging
    if (arrangeNew != null && sid != null) {
        ArrangeDialog(
            sid = sid,
            current = eps,
            added = arrangeNew,
            onSaved = {
                eps = it
                arranging = null
            },
            onDismiss = { arranging = null }
        )
    }
    if (labelling) {
        BulkLabelDialog(episodeIds = eps, onDismiss = { labelling = false })
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (sid == null) "Create main group" else "Edit group") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Group name") },
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                SegmentedControl(
                    options = listOf("Series", "Movie", "FanDub"),
                    selectedIndex = when (kind) {
                        GroupKind.MOVIE -> 1
                        GroupKind.FANDUB -> 2
                        else -> 0
                    },
                    onSelect = { i ->
                        kind = when (i) {
                            1 -> GroupKind.MOVIE
                            2 -> GroupKind.FANDUB
                            else -> GroupKind.SERIES
                        }
                    },
                    enabled = !saving
                )
                Spacer(Modifier.height(8.dp))
                Text(eps.size.toString() + " episodes", style = MaterialTheme.typography.bodySmall)
                if (sid != null) {
                    TextButton(onClick = { adding = true }, enabled = !saving) { Text("Add episodes") }
                    TextButton(onClick = { labelling = true }, enabled = !saving) { Text("Label Season / Episode") }
                    TextButton(onClick = { eps = sortBySeasonEpisode(eps) }, enabled = !saving) {
                        Text("Sort by Season / Episode")
                    }
                    if (eps != episodeIds) {
                        Text("Tap Save to keep the changes.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { picker.launch("image/*") }, enabled = !saving) {
                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Choose cover")
                }
                Text(
                    if (coverPath != null) {
                        "New cover selected."
                    } else if (existingCoverFileId != 0) {
                        "Keeping the current cover."
                    } else {
                        "No cover: the first episode thumbnail is used."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                if (sid != null && onDeleted != null) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        onClick = {
                            if (confirmDelete) delete() else confirmDelete = true
                        },
                        enabled = !saving
                    ) {
                        Text(
                            if (confirmDelete) "Tap again to delete this group" else "Delete group",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                val e = error
                if (e != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(e, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (saving) {
                    Spacer(Modifier.height(12.dp))
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { save() }, enabled = !saving) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        }
    )
}

/** Writes group messages into the config channel. */
object SeriesAdmin {
    fun save(
        sid: String,
        title: String,
        kind: String,
        episodeIds: List<Long>,
        coverPath: String?,
        onDone: (Boolean, String?) -> Unit
    ) {
        val json = JSONObject()
        json.put("type", "series")
        json.put("sid", sid)
        json.put("title", title)
        json.put("kind", kind)
        // Parts go first, so the group message never points at parts that are not there.
        val parts = ArrayList<String>()
        if (episodeIds.size > EPS_PER_MESSAGE) {
            val ver = java.lang.Long.toString(System.currentTimeMillis(), 36)
            episodeIds.chunked(EPS_PER_MESSAGE).forEachIndexed { n, ids ->
                val part = JSONObject().put("type", "eps").put("sid", sid).put("ver", ver)
                parts.add(part.put("n", n).put("eps", JSONArray(ids)).toString())
            }
            json.put("ver", ver)
            json.put("parts", parts.size)
        } else {
            json.put("eps", JSONArray(episodeIds))
        }
        parts.add(json.toString())

        val done: (Boolean, String?) -> Unit = { ok, err ->
            if (ok) ConfigCleanup.run(sid)
            onDone(ok, err)
        }
        if (coverPath == null) {
            sendAll(parts, 0, done)
        } else {
            sendCover(sid, coverPath) { ok, err ->
                if (ok) {
                    sendAll(parts, 0, done)
                } else {
                    onDone(false, err)
                }
            }
        }
    }

    private fun sendAll(texts: List<String>, index: Int, onDone: (Boolean, String?) -> Unit) {
        sendText(texts[index]) { ok, err ->
            if (!ok || index == texts.lastIndex) {
                onDone(ok, err)
            } else {
                MainScope().launch {
                    delay(1200)
                    sendAll(texts, index + 1, onDone)
                }
            }
        }
    }

    fun delete(sid: String, onDone: (Boolean, String?) -> Unit) {
        val json = JSONObject()
        json.put("type", "series")
        json.put("sid", sid)
        json.put("deleted", true)
        sendText(json.toString()) { ok, err ->
            if (ok) ConfigCleanup.run(sid)
            onDone(ok, err)
        }
    }

    fun refreshLater() {
        MainScope().launch {
            delay(4000)
            SeriesRepository.refresh()
        }
    }

    internal fun sendText(text: String, onDone: (Boolean, String?) -> Unit) {
        val formatted = TdApi.FormattedText()
        formatted.text = text
        formatted.entities = arrayOf()

        val inputText = TdApi.InputMessageText()
        inputText.text = formatted
        inputText.clearDraft = false

        ConfigRepository.sendToConfig(inputText, onDone)
    }

    fun removeHero(sid: String, onDone: (Boolean, String?) -> Unit) {
        val json = JSONObject().put("type", "hero").put("sid", sid).put("clear", true)
        sendText(json.toString(), onDone)
    }

    fun sendHero(sid: String, path: String, onDone: (Boolean, String?) -> Unit) =
        sendPhoto("hero", sid, path, onDone)

    private fun sendCover(sid: String, path: String, onDone: (Boolean, String?) -> Unit) =
        sendPhoto("cover", sid, path, onDone)

    private fun sendPhoto(type: String, sid: String, path: String, onDone: (Boolean, String?) -> Unit) {
        val json = JSONObject()
        json.put("type", type)
        json.put("sid", sid)

        val formatted = TdApi.FormattedText()
        formatted.text = json.toString()
        formatted.entities = arrayOf()

        val inputFile = TdApi.InputFileLocal()
        inputFile.path = path

        val inputPhoto = TdApi.InputPhoto()
        inputPhoto.photo = inputFile

        val inputMessagePhoto = TdApi.InputMessagePhoto()
        inputMessagePhoto.photo = inputPhoto
        inputMessagePhoto.caption = formatted

        ConfigRepository.sendToConfig(inputMessagePhoto, onDone)
    }
}

/** Rename qualities, take one out, or unlink them all. */
@Composable
private fun QualityDialog(main: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var list by remember(main) { mutableStateOf(com.tgmedia.app.series.QualityStore.sets[main].orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Qualities") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                list.forEach { v ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = v.label,
                            onValueChange = { new ->
                                list = list.map { if (it.messageId == v.messageId) it.copy(label = new) else it }
                            },
                            label = { Text(if (v.messageId == main) "Main video" else "Copy") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        if (v.messageId != main) {
                            TextButton(onClick = { list = list.filter { it.messageId != v.messageId } }) {
                                Text("Remove")
                            }
                        }
                    }
                }
                TextButton(onClick = {
                    QualityAdmin.save(context, main, emptyList())
                    onDismiss()
                }) {
                    Text("Unlink all", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (QualityAdmin.save(context, main, list)) onDismiss()
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

private class LinkRow(val id: Long, val caption: String, val detected: Int, val size: String)

/** "345 MB · 1280×720". A 1 GB or larger file is shown in GB. */
private fun sizeText(bytes: Long, width: Int, height: Int): String {
    val mb = bytes / (1024.0 * 1024.0)
    val file = when {
        bytes <= 0L -> "unknown"
        mb >= 1024 -> String.format(java.util.Locale.US, "%.2f GB", mb / 1024)
        else -> String.format(java.util.Locale.US, "%.0f MB", mb)
    }
    return file + " · " + width + "×" + height
}

/**
 * Names the qualities of the selected videos before anything is saved. The boxes start empty;
 * Auto detect fills them, and OK saves.
 */
@Composable
internal fun QualityLinkDialog(ids: List<Long>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = com.tgmedia.app.series.QualityStore
    val first = ids.first()
    // A set that already exists keeps its main video and names; the others are added to it.
    val old = remember(ids) { store.sets[first].orEmpty() }
    val wanted = remember(ids) { ids.filter { id -> old.none { it.messageId == id } } }
    var rows by remember(ids) { mutableStateOf<List<LinkRow>?>(null) }
    var labels by remember(ids) { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var main by remember(ids) { mutableStateOf(first) }
    var error by remember(ids) { mutableStateOf<String?>(null) }
    var showSizes by remember(ids) { mutableStateOf(false) }

    LaunchedEffect(ids) {
        if (ids.drop(1).any { store.sets.containsKey(it) }) {
            error = "A later selection already has qualities. Select it first, or unlink it."
            return@LaunchedEffect
        }
        val chatId = com.tgmedia.app.telegram.ChannelRepository.currentChatId()
        com.tgmedia.app.telegram.TelegramAuth.request(TdApi.GetMessages(chatId, wanted.toLongArray())) { r ->
            val found = (r as? TdApi.Messages)?.messages?.mapNotNull { m ->
                val content = m?.content as? TdApi.MessageVideo ?: return@mapNotNull null
                val video = content.video ?: return@mapNotNull null
                val caption = content.caption?.text ?: ""
                val detected = com.tgmedia.app.series.CaptionParser.parse(caption)?.quality
                    ?: QualityAdmin.standardSide(video.width, video.height)
                val bytes = video.video?.let { maxOf(it.size, it.expectedSize) } ?: 0L
                LinkRow(m.id, caption, detected, sizeText(bytes, video.width, video.height))
            } ?: emptyList()
            if (found.size != wanted.size) {
                error = "Select videos only, then try again."
            } else {
                rows = found
            }
        }
    }

    /** Two videos of the same size get "720p", "720p (2)". */
    fun detect() {
        showSizes = true
        val used = old.map { it.label }.toMutableSet()
        labels = rows.orEmpty().associate { row ->
            val base = row.detected.toString() + "p"
            var label = base
            var n = 2
            while (!used.add(label)) label = base + " (" + n++ + ")"
            row.id to label
        }
    }

    val list = rows
    val ready = list != null && list.isNotEmpty() && list.all { !labels[it.id].isNullOrBlank() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Qualities") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                val problem = error
                if (problem != null) {
                    Text(problem, color = MaterialTheme.colorScheme.error)
                } else if (list == null) {
                    Text("Loading...")
                } else {
                    TextButton(onClick = { detect() }) { Text("Auto detect") }
                    if (old.isNotEmpty()) {
                        Text("Already linked: " + old.joinToString { it.label }, style = MaterialTheme.typography.bodySmall)
                    }
                    list.forEach { row ->
                        Text(
                            row.caption.replace('\n', ' ').take(80).ifBlank { "Video " + row.id },
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (showSizes) {
                            Text("Size: " + row.size, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedTextField(
                            value = labels[row.id] ?: "",
                            onValueChange = { v -> labels = labels + (row.id to v) },
                            label = { Text("Quality") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (old.isEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = main == row.id, onClick = { main = row.id })
                                Text("Main video", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = ready,
                onClick = {
                    val added = list.orEmpty().map { row ->
                        val label = labels[row.id].orEmpty().trim()
                        // A renamed label such as "HD" keeps the detected size.
                        val height = label.takeWhile { it.isDigit() }.toIntOrNull() ?: row.detected
                        com.tgmedia.app.series.QualityVariant(row.id, label, height)
                    }
                    val all = old + added.sortedBy { if (it.messageId == main) 0 else 1 }
                    if (QualityAdmin.save(context, main, all)) onDismiss()
                }
            ) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Links posts of one video as its qualities. */
object QualityAdmin {
    internal fun toast(context: android.content.Context, text: String) {
        MainScope().launch {
            android.widget.Toast.makeText(context.applicationContext, text, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /**
     * The usual name of a video size. Either side may reach it, so a wide 1920x800 film is
     * 1080p and portrait videos work too. Sizes within 8% count.
     */
    internal fun standardSide(width: Int, height: Int): Int {
        val short = minOf(width, height)
        val long = maxOf(width, height)
        val tiers = listOf(2160 to 3840, 1440 to 2560, 1080 to 1920, 720 to 1280, 480 to 854, 360 to 640, 240 to 426, 144 to 256)
        return tiers.firstOrNull { (s, l) -> short >= s * 0.92 || long >= l * 0.92 }?.first ?: short
    }

    /** False when the names are not usable, so nothing was sent. */
    fun save(context: android.content.Context, main: Long, list: List<com.tgmedia.app.series.QualityVariant>): Boolean {
        val clean = list.map { it.copy(label = it.label.trim()) }
        if (clean.any { it.label.isEmpty() } || clean.map { it.label }.toSet().size != clean.size) {
            toast(context, "Every quality needs its own name: " + clean.joinToString { it.label })
            return false
        }
        val arr = JSONArray()
        clean.forEach { arr.put(JSONObject().put("id", it.messageId).put("q", it.label).put("h", it.height)) }
        val json = JSONObject().put("type", "quality").put("id", main).put("v", arr)
        SeriesAdmin.sendText(json.toString()) { ok, err ->
            MainScope().launch {
                if (ok) {
                    com.tgmedia.app.series.QualityStore.put(main, clean)
                    GroupSelection.cancel()
                    SeriesAdmin.refreshLater()
                    toast(context, if (clean.isEmpty()) "Unlinked" else "Saved: " + clean.joinToString { it.label })
                } else {
                    toast(context, err ?: "Failed to save.")
                }
            }
        }
        return true
    }
}
