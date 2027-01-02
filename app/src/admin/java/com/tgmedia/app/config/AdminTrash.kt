package com.tgmedia.app.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.tgmedia.app.series.QualityStore
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.telegram.TelegramAuth
import com.tgmedia.app.ui.components.glassSurface
import com.tgmedia.app.ui.theme.LocalAppLook
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** Every post of one video: the main one and its other qualities. */
private fun postsOf(main: Long): List<Long> =
    (listOf(main) + QualityStore.sets[main].orEmpty().map { it.messageId }).distinct()

/** Saves one mark for many videos. Long lists go in several messages. */
private suspend fun mark(type: String, ids: List<Long>): String? {
    for (chunk in ids.chunked(150)) {
        val problem = send(JSONObject().put("type", type).put("ids", JSONArray(chunk)))
        if (problem != null) return problem
    }
    return null
}

/** Moves a video and all its qualities to the Deleted tab. */
@Composable
fun AdminDeleteButton(main: Long) {
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    TextButton(onClick = { ask = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
    if (!ask) return
    AlertDialog(
        onDismissRequest = { if (!busy) ask = false },
        title = { Text("Delete this video?") },
        text = { Text(error ?: "It moves to the Deleted tab with all its qualities. You can restore it there.") },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    val ids = postsOf(main)
                    error = mark("hidden", ids)
                    busy = false
                    if (error == null) {
                        SeriesRepository.hideLocal(ids)
                        ask = false
                    }
                }
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { ask = false }, enabled = !busy) { Text("Cancel") } }
    )
}

/** Deleted videos: bring one back, or remove it from the channel for good. */
@Composable
fun DeletedTab(query: String) {
    val hidden by SeriesRepository.hidden.collectAsState()
    val purged by SeriesRepository.purged.collectAsState()
    val scope = rememberCoroutineScope()
    val gone = hidden - purged
    // One card for one video, whatever number of qualities it has.
    val entries = gone.groupBy { QualityStore.mainOf(it) }
    var items by remember { mutableStateOf<Map<Long, MediaItem>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<List<Long>?>(null) }

    LaunchedEffect(gone) {
        ChannelRepository.fetchByIds(gone.toList()) { found ->
            items = found.associateBy { it.messageId }
            loading = false
        }
    }

    val shown = entries.keys.sortedDescending().filter { main ->
        query.isBlank() || entries.getValue(main).any { items[it]?.caption.orEmpty().contains(query.trim(), true) }
    }

    fun restore(ids: List<Long>) {
        busy = true
        scope.launch {
            val problem = mark("unhidden", ids)
            if (problem == null) SeriesRepository.restoreLocal(ids)
            message = problem ?: ""
            busy = false
        }
    }

    fun removeForGood(ids: List<Long>) {
        busy = true
        scope.launch {
            val result = suspendCoroutine<TdApi.Object?> { next ->
                TelegramAuth.request(
                    TdApi.DeleteMessages(ChannelRepository.currentChatId(), ids.toLongArray(), true)
                ) { r -> next.resume(r as? TdApi.Object) }
            }
            if (result is TdApi.Ok) {
                val problem = mark("purged", ids)
                SeriesRepository.purgeLocal(ids)
                message = if (problem == null) "" else "Removed, but the list was not saved: " + problem
            } else {
                message = "Could not delete: " + ((result as? TdApi.Error)?.message ?: "no answer")
            }
            busy = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (message.isNotEmpty()) {
            Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
        }
        if (shown.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("Nothing deleted.")
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(shown, key = { it }) { main ->
                    val ids = entries.getValue(main)
                    val title = ids.firstNotNullOfOrNull { items[it]?.caption?.ifBlank { null } }
                        ?: if (loading) "Loading..." else "Video " + main
                    val size = ids.sumOf { items[it]?.sizeBytes ?: 0L }
                    Column(
                        modifier = Modifier.fillMaxWidth().glassSurface(LocalAppLook.current.radius).padding(12.dp)
                    ) {
                        Text(title, maxLines = 3)
                        Text(
                            ids.size.toString() + " file(s), " + size / 1_000_000 + " MB",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row {
                            TextButton(onClick = { restore(ids) }, enabled = !busy) { Text("Restore") }
                            TextButton(onClick = { removing = ids }, enabled = !busy) {
                                Text("Delete forever", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    val doomed = removing
    if (doomed != null) {
        val size = doomed.sumOf { items[it]?.sizeBytes ?: 0L }
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Delete forever?") },
            text = {
                Text(
                    doomed.size.toString() + " file(s), " + size / 1_000_000 +
                        " MB will be removed from the channel. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    removeForGood(doomed)
                }) { Text("Delete forever", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } }
        )
    }
}
