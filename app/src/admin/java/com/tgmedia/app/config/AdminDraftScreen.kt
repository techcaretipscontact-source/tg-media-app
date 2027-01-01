package com.tgmedia.app.config

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tgmedia.app.series.GroupKind
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.channel.ThumbnailImage
import com.tgmedia.app.ui.components.SegmentedControl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** Reads the captions, lets the admin fix the result, and saves only when asked. */
@Composable
internal fun AutoOrganizeDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<Draft?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var scan by remember { mutableStateOf(0) }
    var open by remember { mutableStateOf<String?>(null) }
    var askRescan by remember { mutableStateOf(false) }
    var askAi by remember { mutableStateOf(false) }
    var editKey by remember { mutableStateOf(false) }

    fun set(d: Draft) {
        draft = d
        DraftStore.save(context, d)
    }

    LaunchedEffect(scan) {
        busy = true
        draft = null
        open = null
        message = "Reading saved groups..."
        // Without the saved groups and links, a second copy of everything could be made.
        val loaded = suspendCoroutine<Boolean> { next -> SeriesRepository.refresh { next.resume(it) } }
        if (!loaded) {
            message = "Could not read the config channel. Check your connection."
            busy = false
            return@LaunchedEffect
        }
        ConfigRepository.refresh()
        val kept = DraftStore.load(context)
        if (kept != null && kept.groups.any { it.dirty }) {
            draft = kept
            message = "Saved draft opened. Tap Rescan to read new uploads."
        } else {
            val videos = loadAllVideos { message = "Reading videos... " + it }
            if (videos == null) {
                message = "Could not read all videos. Wait a little, then tap Rescan."
            } else {
                set(buildDraft(videos))
                message = ""
            }
        }
        busy = false
    }

    fun save(sids: List<String>) {
        busy = true
        scope.launch {
            var problem: String? = null
            for (sid in sids) {
                val d = draft ?: break
                problem = saveGroup(d, sid, ::set) { message = it }
                if (problem != null) break
            }
            SeriesAdmin.refreshLater()
            ConfigRepository.refresh()
            message = if (problem == null) "Saved." else "Stopped: " + problem
            if (draft?.group(open ?: "") == null) open = null
            busy = false
        }
    }

    // The draft is replaced only when the AI finished without a problem.
    fun runAi() {
        busy = true
        scope.launch {
            val videos = loadAllVideos { message = "Reading videos... " + it }
            if (videos == null) {
                message = "Could not read all videos. Wait a little, then try again."
            } else {
                val result = AdminAi.read(context, videos) { message = it }
                if (result.problem != null) {
                    message = result.problem
                } else {
                    open = null
                    set(buildDraft(result.videos, result.names))
                    message = "AI read " + result.read + " captions and matched " + result.names.size +
                        " names. Check them before saving."
                }
            }
            busy = false
        }
    }

    Dialog(
        onDismissRequest = { if (!busy) { if (open != null) open = null else onDismiss() } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        // A full-size dialog can be taller than what the phone shows, which hides the end of a list.
        val height = (LocalConfiguration.current.screenHeightDp * 0.85f).dp
        Surface(modifier = Modifier.fillMaxWidth().height(height)) {
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { if (open != null) open = null else onDismiss() }, enabled = !busy) {
                        Text(if (open != null) "Back" else "Close")
                    }
                    Text("Draft", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { askRescan = true }, enabled = !busy) { Text("Rescan") }
                }
                Row {
                    TextButton(
                        onClick = { if (AdminAi.key(context).isEmpty()) editKey = true else askAi = true },
                        enabled = !busy && draft != null
                    ) { Text("Read with AI") }
                    TextButton(onClick = { editKey = true }, enabled = !busy) { Text("AI key") }
                }
                if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
                val d = draft
                if (d != null) {
                    // Above the list, so it can never end up below the edge of the screen.
                    val shown = open?.let { d.group(it) }
                    val ready = if (shown == null) d.groups.filter { it.dirty && !it.skipped }.map { it.sid }
                        else if (shown.dirty) listOf(shown.sid) else emptyList()
                    Button(
                        onClick = { save(ready) },
                        enabled = !busy && ready.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (shown == null) "Save all (" + ready.size + ")" else "Save this group")
                    }
                    val group = open?.let { d.group(it) }
                    if (group == null) {
                        GroupList(d, busy, Modifier.weight(1f), onOpen = { open = it }, onChange = ::set)
                    } else {
                        GroupEditor(d, group, busy, Modifier.weight(1f), onChange = { next ->
                            set(next)
                            if (next.group(group.sid) == null) open = null
                        })
                    }
                }
            }
        }
    }

    if (editKey) {
        KeyDialog(onDismiss = { editKey = false })
    }
    if (askAi) {
        AlertDialog(
            onDismissRequest = { askAi = false },
            title = { Text("Read with AI?") },
            text = { Text("Captions are sent to Google. Draft edits that are not saved will be lost.") },
            confirmButton = {
                TextButton(onClick = {
                    askAi = false
                    runAi()
                }) { Text("Start") }
            },
            dismissButton = { TextButton(onClick = { askAi = false }) { Text("Cancel") } }
        )
    }
    if (askRescan) {
        AlertDialog(
            onDismissRequest = { askRescan = false },
            title = { Text("Rescan?") },
            text = { Text("Edits that are not saved will be lost.") },
            confirmButton = {
                TextButton(onClick = {
                    askRescan = false
                    DraftStore.clear(context)
                    scan++
                }) { Text("Rescan") }
            },
            dismissButton = { TextButton(onClick = { askRescan = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun KeyDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(AdminAi.model(context)) }
    val saved = remember { AdminAi.key(context) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI key") },
        text = {
            Column {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text(if (saved.isEmpty()) "Gemini API key" else "New key (empty keeps the saved one)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                AdminAi.save(context, key.ifBlank { saved }, model)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun GroupList(
    draft: Draft,
    busy: Boolean,
    modifier: Modifier,
    onOpen: (String) -> Unit,
    onChange: (Draft) -> Unit
) {
    val changed = draft.groups.filter { it.dirty }
    val others = draft.groups.filter { !it.dirty }
    var showOthers by remember { mutableStateOf(false) }
    LazyColumn(modifier = modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 48.dp)) {
        item { Text(draft.report, style = MaterialTheme.typography.bodySmall) }
        item { Heading("To save (" + changed.size + ")") }
        items(changed, key = { it.sid }) { g ->
            GroupRow(g, onOpen = { if (!busy) onOpen(g.sid) }) {
                TextButton(
                    onClick = { onChange(draft.change(g.sid) { it.copy(skipped = !it.skipped) }) },
                    enabled = !busy
                ) { Text(if (g.skipped) "Include" else "Skip") }
            }
        }
        item {
            TextButton(onClick = { showOthers = !showOthers }) {
                Text((if (showOthers) "Hide" else "Show") + " unchanged groups (" + others.size + ")")
            }
        }
        if (showOthers) {
            items(others, key = { it.sid }) { g -> GroupRow(g, onOpen = { if (!busy) onOpen(g.sid) }) {} }
        }
    }
}

@Composable
private fun GroupRow(g: DraftGroup, onOpen: () -> Unit, action: @Composable () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(g.name, fontWeight = FontWeight.Bold)
            val state = if (g.skipped) " · skipped" else if (g.isNew) " · new" else ""
            Text(
                kindName(g.kind) + " · " + g.episodes.size + " episodes" + state,
                style = MaterialTheme.typography.bodySmall
            )
            warningsOf(g).forEach {
                Text("⚠ " + it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        action()
    }
}

@Composable
private fun GroupEditor(
    draft: Draft,
    group: DraftGroup,
    busy: Boolean,
    modifier: Modifier,
    onChange: (Draft) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember(group.sid) { mutableStateOf<Long?>(null) }
    var merging by remember(group.sid) { mutableStateOf(false) }
    var thumbs by remember(group.sid) { mutableStateOf<Map<Long, MediaItem>>(emptyMap()) }
    val ids = group.episodes.map { it.main }
    LaunchedEffect(ids) {
        ChannelRepository.fetchByIds(ids) { list -> thumbs = list.associateBy { it.messageId } }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val path = withContext(Dispatchers.IO) {
                    prepareImage(context, uri)?.let { DraftStore.keepImage(context, it) }
                }
                if (path != null) onChange(draft.change(group.sid) { it.copy(coverPath = path) })
            }
        }
    }

    LazyColumn(modifier = modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 48.dp)) {
        item {
            OutlinedTextField(
                value = group.name,
                onValueChange = { v -> onChange(draft.change(group.sid) { it.copy(name = v) }) },
                label = { Text("Group name") },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            val kinds = listOf(GroupKind.SERIES, GroupKind.MOVIE, GroupKind.FANDUB)
            SegmentedControl(
                options = listOf("Series", "Movie", "FanDub"),
                selectedIndex = kinds.indexOf(group.kind).coerceAtLeast(0),
                onSelect = { i -> onChange(draft.change(group.sid) { it.copy(kind = kinds[i]) }) },
                enabled = !busy
            )
            Row {
                TextButton(onClick = { picker.launch("image/*") }, enabled = !busy) {
                    Text(if (group.coverPath != null) "New cover selected" else "Choose cover")
                }
                TextButton(onClick = { merging = true }, enabled = !busy) { Text("Join with another group") }
            }
            Heading("Episodes (" + group.episodes.size + ")")
        }
        items(group.episodes, key = { it.main }) { ep ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { if (!busy) editing = ep.main }.padding(vertical = 6.dp)
            ) {
                val item = thumbs[ep.main]
                ThumbnailImage(item?.miniThumbnail, item?.thumbnailFileId ?: 0)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(ep.name(), fontWeight = FontWeight.Medium)
                    Text(ep.title ?: ep.info, style = MaterialTheme.typography.bodySmall)
                    Text(ep.qualities.joinToString { it.label }, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    val main = editing
    val episode = main?.let { m -> group.episodes.firstOrNull { it.main == m } }
    if (episode != null) {
        EpisodeDialog(draft, group, episode, onChange = onChange, onClose = { editing = null })
    }
    if (merging) {
        ChooseDialog(
            title = "Join \"" + group.name + "\" into",
            options = draft.groups.filter { it.sid != group.sid }.map { it.sid to (it.name + " · " + kindName(it.kind)) },
            onPick = { target ->
                merging = false
                onChange(draft.merge(group.sid, target))
            },
            onDismiss = { merging = false }
        )
    }
}

/** One screen for an episode: numbers, title, picture, qualities and where it belongs. */
@Composable
private fun EpisodeDialog(
    draft: Draft,
    group: DraftGroup,
    ep: DraftEpisode,
    onChange: (Draft) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val overrides by ConfigRepository.overrides.collectAsState()
    val oldTitle = overrides[ep.main]?.title ?: ""
    var season by remember(ep.main) { mutableStateOf(ep.season?.toString() ?: "") }
    var number by remember(ep.main) { mutableStateOf(ep.episode?.toString() ?: "") }
    var total by remember(ep.main) { mutableStateOf(ep.absolute?.toString() ?: "") }
    var title by remember(ep.main) { mutableStateOf(ep.title ?: oldTitle) }
    var labels by remember(ep.main, ep.qualities) { mutableStateOf(ep.qualities.associate { it.id to it.label }) }
    var movingEpisode by remember { mutableStateOf(false) }
    // The quality being moved, and then the group picked for it.
    var movingQuality by remember { mutableStateOf<Long?>(null) }
    var targetGroup by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val path = withContext(Dispatchers.IO) {
                    prepareImage(context, uri)?.let { DraftStore.keepImage(context, it) }
                }
                if (path != null) {
                    onChange(draft.changeEpisode(group.sid, ep.main) { it.copy(thumbPath = path, clearThumb = false) })
                }
            }
        }
    }

    /** The draft with what is typed here, or null when the quality names clash. */
    fun typed(): Draft? {
        val names = ep.qualities.map { (labels[it.id] ?: it.label).trim() }
        if (names.any { it.isEmpty() } || names.toSet().size != names.size) {
            error = "Every quality needs its own name."
            return null
        }
        return draft.changeEpisode(group.sid, ep.main) { e ->
            e.copy(
                season = season.toIntOrNull(),
                episode = number.toIntOrNull(),
                absolute = total.toIntOrNull(),
                title = if (title.trim() == oldTitle) null else title.trim(),
                qualities = e.qualities.map { it.copy(label = (labels[it.id] ?: it.label).trim()) }
            )
        }
    }

    fun done() {
        val changed = season != (ep.season?.toString() ?: "") || number != (ep.episode?.toString() ?: "") ||
            total != (ep.absolute?.toString() ?: "") || title != (ep.title ?: oldTitle) ||
            ep.qualities.any { labels[it.id] != it.label }
        if (!changed) {
            onClose()
            return
        }
        val next = typed() ?: return
        onChange(next)
        onClose()
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(ep.name()) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Row {
                    Digits("Season", season, Modifier.weight(1f)) { season = it }
                    Digits("Episode", number, Modifier.weight(1f)) { number = it }
                    Digits("Total", total, Modifier.weight(1f)) { total = it }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title (empty = original)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row {
                    TextButton(onClick = { picker.launch("image/*") }) {
                        Text(if (ep.thumbPath != null) "New picture selected" else "Choose thumbnail")
                    }
                    TextButton(onClick = {
                        onChange(draft.changeEpisode(group.sid, ep.main) { it.copy(thumbPath = null, clearThumb = true) })
                    }) { Text(if (ep.clearThumb) "Original ✓" else "Original") }
                }
                Heading("Qualities")
                ep.qualities.forEach { q ->
                    OutlinedTextField(
                        value = labels[q.id] ?: q.label,
                        onValueChange = { v -> labels = labels + (q.id to v) },
                        label = { Text(if (q.id == ep.main) "Main video" else "Copy") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row {
                        if (q.id != ep.main) {
                            TextButton(onClick = {
                                val next = typed()
                                if (next != null) {
                                    onChange(next.changeEpisode(group.sid, ep.main) { it.copy(main = q.id) })
                                    onClose()
                                }
                            }) { Text("Make main") }
                        }
                        TextButton(onClick = { movingQuality = q.id }) { Text("Move to...") }
                        TextButton(onClick = { onChange(draft.removeQuality(group.sid, ep.main, q.id)); onClose() }) {
                            Text("Remove")
                        }
                    }
                }
                Heading("Episode")
                Row {
                    TextButton(onClick = { movingEpisode = true }) { Text("Move to group...") }
                    TextButton(onClick = { onChange(draft.removeEpisode(group.sid, ep.main)); onClose() }) {
                        Text("Remove", color = MaterialTheme.colorScheme.error)
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { done() }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )

    val otherGroups = draft.groups.filter { it.sid != group.sid }.map { it.sid to (it.name + " · " + kindName(it.kind)) }
    if (movingEpisode) {
        ChooseDialog("Move to group", otherGroups, onPick = { to ->
            movingEpisode = false
            onChange(draft.moveEpisode(group.sid, ep.main, to))
            onClose()
        }, onDismiss = { movingEpisode = false })
    }
    val quality = movingQuality
    if (quality != null) {
        val to = targetGroup
        if (to == null) {
            ChooseDialog(
                "Move quality to which group?",
                draft.groups.map { it.sid to (it.name + " · " + kindName(it.kind)) },
                onPick = { targetGroup = it },
                onDismiss = { movingQuality = null }
            )
        } else {
            val targets = draft.group(to)?.episodes.orEmpty().filter { !(to == group.sid && it.main == ep.main) }
            ChooseDialog(
                "Which episode?",
                targets.map { it.main.toString() to it.name() },
                onPick = { picked ->
                    movingQuality = null
                    targetGroup = null
                    onChange(draft.moveQuality(group.sid, ep.main, quality, to, picked.toLong()))
                    onClose()
                },
                onDismiss = {
                    movingQuality = null
                    targetGroup = null
                }
            )
        }
    }
}

@Composable
private fun ChooseDialog(
    title: String,
    options: List<Pair<String, String>>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(modifier = Modifier.height(320.dp)) {
                items(options, key = { it.first }) { (key, label) ->
                    TextButton(onClick = { onPick(key) }) { Text(label) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun Digits(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(6)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier.padding(end = 4.dp)
    )
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
}
