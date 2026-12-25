package com.tgmedia.app.config

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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

private const val MAX_EPISODES = 250

/** Top bar button: starts or cancels picking videos for a new group. */
@Composable
fun AdminGroupButton() {
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    val active by GroupSelection.active.collectAsState()
    if (!isAdmin) return
    TextButton(onClick = { if (active) GroupSelection.cancel() else GroupSelection.start() }) {
        Text(if (active) "Cancel" else "Group")
    }
}

/** Bottom bar shown while picking videos. */
@Composable
fun AdminGroupBar() {
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    val active by GroupSelection.active.collectAsState()
    val selected by GroupSelection.selected.collectAsState()
    var dialog by remember { mutableStateOf(false) }
    if (!isAdmin || !active) return

    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                selected.size.toString() + " selected. Tap videos in episode order.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            val context = LocalContext.current
            val linked = selected.size == 1 && com.tgmedia.app.series.QualityStore.sets.containsKey(selected[0])
            TextButton(
                onClick = { QualityAdmin.link(context, selected) },
                enabled = selected.size > 1 || linked
            ) {
                Text(if (linked) "Unlink" else "Quality")
            }
            Button(onClick = { dialog = true }, enabled = selected.isNotEmpty()) {
                Text("Create group")
            }
        }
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
        if (episodeIds.size > MAX_EPISODES) {
            error = "Too many episodes (max " + MAX_EPISODES + ")."
            return
        }
        saving = true
        error = null
        val finalSid = sid ?: java.lang.Long.toString(System.currentTimeMillis(), 36)
        SeriesAdmin.save(finalSid, t, kind, episodeIds, coverPath) { ok, err ->
            scope.launch {
                saving = false
                if (ok) {
                    SeriesRepository.upsertLocal(SeriesGroup(finalSid, t, existingCoverFileId, episodeIds, kind))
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

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (sid == null) "Create group" else "Edit group") },
        text = {
            Column {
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
                Text(episodeIds.size.toString() + " episodes", style = MaterialTheme.typography.bodySmall)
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
        json.put("eps", JSONArray(episodeIds))
        val text = json.toString()

        if (coverPath == null) {
            sendText(text, onDone)
        } else {
            sendCover(sid, coverPath) { ok, err ->
                if (ok) {
                    sendText(text, onDone)
                } else {
                    onDone(false, err)
                }
            }
        }
    }

    fun delete(sid: String, onDone: (Boolean, String?) -> Unit) {
        val json = JSONObject()
        json.put("type", "series")
        json.put("sid", sid)
        json.put("deleted", true)
        sendText(json.toString(), onDone)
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

    private fun sendCover(sid: String, path: String, onDone: (Boolean, String?) -> Unit) {
        val json = JSONObject()
        json.put("type", "cover")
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

/** Links posts of one video as its qualities. The first selected post is the main video. */
object QualityAdmin {
    fun link(context: android.content.Context, ids: List<Long>) {
        fun toast(text: String) {
            MainScope().launch {
                android.widget.Toast.makeText(context.applicationContext, text, android.widget.Toast.LENGTH_LONG).show()
            }
        }
        val main = ids.first()
        if (ids.size == 1) {
            save(main, emptyList(), ::toast)
            return
        }
        val chatId = com.tgmedia.app.telegram.ChannelRepository.currentChatId()
        com.tgmedia.app.telegram.TelegramAuth.request(TdApi.GetMessages(chatId, ids.toLongArray())) { r ->
            val found = (r as? TdApi.Messages)?.messages?.mapNotNull { m ->
                val video = (m?.content as? TdApi.MessageVideo)?.video ?: return@mapNotNull null
                // The shorter side names the quality, so portrait videos work too.
                com.tgmedia.app.series.QualityVariant(m.id, minOf(video.width, video.height).toString() + "p")
            } ?: emptyList()
            when {
                found.size != ids.size -> toast("Select videos only, then try again.")
                found.map { it.label }.toSet().size != found.size ->
                    toast("Two videos have the same resolution: " + found.joinToString { it.label })
                else -> save(main, found, ::toast)
            }
        }
    }

    private fun save(main: Long, list: List<com.tgmedia.app.series.QualityVariant>, toast: (String) -> Unit) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.messageId).put("q", it.label)) }
        val json = JSONObject().put("type", "quality").put("id", main).put("v", arr)
        SeriesAdmin.sendText(json.toString()) { ok, err ->
            MainScope().launch {
                if (ok) {
                    com.tgmedia.app.series.QualityStore.put(main, list)
                    GroupSelection.cancel()
                    SeriesAdmin.refreshLater()
                    toast(if (list.isEmpty()) "Unlinked" else "Saved: " + list.joinToString { it.label })
                } else {
                    toast(err ?: "Failed to save.")
                }
            }
        }
    }
}
