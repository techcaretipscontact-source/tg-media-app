package com.tgmedia.app.config

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.platform.LocalContext
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.net.Uri
import com.tgmedia.app.ui.nameLines
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.series.EpisodeBadge
import com.tgmedia.app.series.HomeConfig
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.ChannelState
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.channel.ThumbnailImage
import com.tgmedia.app.ui.components.GlassCard
import com.tgmedia.app.ui.components.PosterImage
import com.tgmedia.app.ui.components.ScreenTopBar
import com.tgmedia.app.ui.components.pressable
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.ui.home.groupSubtitle
import com.tgmedia.app.ui.home.rememberCover
import com.tgmedia.app.ui.theme.LocalAppLook
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_FEATURED = 10
private const val MAX_LATEST = 200

/** Writes the Home choices and the episode badges into the config channel. */
object HomeAdmin {
    fun saveFeatured(ids: List<String>, onDone: (Boolean, String?) -> Unit) {
        val json = JSONObject()
        json.put("type", "home")
        json.put("featured", JSONArray(ids))
        send(json, onDone)
    }

    fun saveLatest(ids: List<Long>, onDone: (Boolean, String?) -> Unit) {
        val json = JSONObject()
        json.put("type", "home")
        json.put("latest", JSONArray(ids))
        send(json, onDone)
    }

    /** Both numbers empty removes the badge. */
    fun saveBadge(id: Long, season: Int?, episode: Int?, absolute: Int? = null, onDone: (Boolean, String?) -> Unit) {
        val json = JSONObject()
        json.put("type", "badge")
        json.put("id", id)
        if (season == null && episode == null) {
            json.put("clear", true)
        } else {
            if (season != null) json.put("s", season)
            if (episode != null) json.put("e", episode)
            if (absolute != null) json.put("a", absolute)
        }
        send(json, onDone)
    }

    private fun send(json: JSONObject, onDone: (Boolean, String?) -> Unit) {
        val formatted = TdApi.FormattedText()
        formatted.text = json.toString()
        formatted.entities = arrayOf()

        val inputText = TdApi.InputMessageText()
        inputText.text = formatted
        inputText.clearDraft = false

        ConfigRepository.sendToConfig(inputText, onDone)
    }
}

/** Small "Edit" link next to a Home section. Only the admin sees it. */
@Composable
fun AdminHomeEditButton(label: String, onClick: () -> Unit) {
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    if (!isAdmin) return
    val look = LocalAppLook.current
    Row(
        modifier = Modifier
            .pressable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Edit, contentDescription = null, tint = look.accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = look.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** "Label" link under an episode: set the Season and Episode numbers for its red badge. */
@Composable
fun AdminBadgeButton(messageId: Long, badge: EpisodeBadge?) {
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    var open by remember { mutableStateOf(false) }
    if (!isAdmin) return
    val look = LocalAppLook.current
    val current = badge?.label()
    Text(
        text = if (current != null) "Label: " + current else "Add label",
        color = look.accent,
        fontSize = 13.sp,
        modifier = Modifier
            .pressable { open = true }
            .padding(vertical = 8.dp)
    )
    if (open) {
        BadgeDialog(messageId = messageId, badge = badge, onDismiss = { open = false })
    }
}

@Composable
private fun BadgeDialog(messageId: Long, badge: EpisodeBadge?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var season by remember { mutableStateOf(badge?.season?.toString() ?: "") }
    var episode by remember { mutableStateOf(badge?.episode?.toString() ?: "") }
    var total by remember { mutableStateOf(badge?.absolute?.toString() ?: "") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun save() {
        val a = total.toIntOrNull()
        val s = season.toIntOrNull()
        val e = episode.toIntOrNull()
        saving = true
        error = null
        HomeAdmin.saveBadge(messageId, s, e, a) { ok, err ->
            scope.launch {
                saving = false
                if (ok) {
                    SeriesRepository.setBadgeLocal(messageId, if (s == null && e == null) null else EpisodeBadge(s, e, a))
                    SeriesAdmin.refreshLater()
                    onDismiss()
                } else {
                    error = err ?: "Failed to save."
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Episode label") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = season,
                        onValueChange = { v -> season = v.filter { it.isDigit() }.take(9) },
                        label = { Text("Season") },
                        singleLine = true,
                        enabled = !saving,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = episode,
                        onValueChange = { v -> episode = v.filter { it.isDigit() }.take(9) },
                        label = { Text("Episode") },
                        singleLine = true,
                        enabled = !saving,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = total,
                    onValueChange = { v -> total = v.filter { it.isDigit() }.take(9) },
                    label = { Text("Total episode number") },
                    singleLine = true,
                    enabled = !saving,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Any numbers work. Fill both for S1 E6, only Episode for E6, only Season for S1. " +
                        "Leave both empty to show no badge.",
                    fontSize = 12.sp
                )
                val e = error
                if (e != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(e, color = androidx.compose.material3.MaterialTheme.colorScheme.error, fontSize = 12.sp)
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

@Composable
private fun IconChip(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val look = LocalAppLook.current
    Box(
        modifier = Modifier
            .size(40.dp)
            .alpha(if (enabled) 1f else 0.3f)
            .pressable(enabled = enabled, onClick = onClick)
            .clip(CircleShape)
            .background(look.text.copy(alpha = 0.10f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = look.text, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SavePill(label: String, enabled: Boolean, saving: Boolean, onClick: () -> Unit) {
    val look = LocalAppLook.current
    val active = enabled && !saving
    Box(
        modifier = Modifier
            .alpha(if (active) 1f else 0.4f)
            .pressable(enabled = active, onClick = onClick)
            .clip(CircleShape)
            .background(look.accent)
            .padding(horizontal = 22.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            if (saving) "Saving..." else label,
            color = look.onAccent,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    val look = LocalAppLook.current
    Text(
        text,
        color = look.text,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp)
    )
}

/** Pick which groups are Featured (3 to 10) and in what order. The first one is the hero. */
@Composable
fun AdminFeaturedEditor(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalAppLook.current
    val series by SeriesRepository.series.collectAsState()
    val home by SeriesRepository.home.collectAsState()
    val scope = rememberCoroutineScope()
    val selected = remember { mutableStateListOf<String>() }
    var loaded by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(series, home.featured) {
        if (!loaded && series.isNotEmpty()) {
            val chosen = home.featured?.filter { id -> series.any { it.id == id } } ?: emptyList()
            selected.clear()
            selected.addAll(if (chosen.isNotEmpty()) chosen else series.take(3).map { it.id })
            loaded = true
        }
    }

    val byId = series.associateBy { it.id }
    val minCount = minOf(3, series.size)
    val count = selected.size
    val valid = count >= minCount && count >= 1 && count <= MAX_FEATURED

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        ScreenTopBar(title = "Featured and hero", onBack = onBack)
        Spacer(Modifier.height(10.dp))
        Text(
            "Pick 3 to 10 groups. The first one is the hero when Home opens, and this order is the swipe order.",
            color = look.textSecondary,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                count.toString() + " / " + MAX_FEATURED,
                color = if (valid) look.text else look.accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            SavePill(label = "Save", enabled = valid, saving = saving) {
                saving = true
                error = null
                val ids = selected.toList()
                HomeAdmin.saveFeatured(ids) { ok, err ->
                    scope.launch {
                        saving = false
                        if (ok) {
                            SeriesRepository.setHomeLocal(HomeConfig(ids, SeriesRepository.home.value.latest))
                            SeriesAdmin.refreshLater()
                            onBack()
                        } else {
                            error = err ?: "Failed to save."
                        }
                    }
                }
            }
        }
        val e = error
        if (e != null) {
            Text(e, color = androidx.compose.material3.MaterialTheme.colorScheme.error, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().rubberBand(),
            contentPadding = PaddingValues(bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "selectedTitle") { SectionLabel("Selected") }
            itemsIndexed(selected.toList(), key = { _, id -> "s_" + id }) { index, id ->
                val g = byId[id]
                if (g != null) {
                    Column {
                    GroupEditorRow(
                        group = g,
                        canUp = index > 0,
                        canDown = index < selected.lastIndex,
                        onUp = { selected.add(index - 1, selected.removeAt(index)) },
                        onDown = { selected.add(index + 1, selected.removeAt(index)) },
                        onRemove = { selected.removeAt(index) }
                    )
                    HeroPhotoRow(g.id)
                    }
                }
            }
            item(key = "availableTitle") { SectionLabel("Available groups") }
            val available = series.filter { it.id !in selected }
            if (available.isEmpty()) {
                item(key = "noneLeft") {
                    Text("Every group is already selected.", color = look.textSecondary, fontSize = 13.sp)
                }
            }
            items(available, key = { "a_" + it.id }) { g ->
                GroupAddRow(group = g, canAdd = selected.size < MAX_FEATURED) {
                    selected.add(g.id)
                }
            }
        }
    }
}

/** The photo shown at the top of All for this group. Sent at once, without the Save button. */
@Composable
private fun HeroPhotoRow(sid: String) {
    val look = LocalAppLook.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val heroes by SeriesRepository.heroes.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun finished(ok: Boolean, err: String?, done: String) {
        scope.launch {
            busy = false
            message = if (ok) done else err ?: "Failed to save."
            if (ok) SeriesAdmin.refreshLater()
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                busy = true
                message = "Uploading..."
                val path = withContext(Dispatchers.IO) { prepareImage(context, uri) }
                if (path == null) {
                    busy = false
                    message = "Could not read the selected image."
                } else {
                    SeriesAdmin.sendHero(sid, path) { ok, err -> finished(ok, err, "Hero photo saved.") }
                }
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(enabled = !busy, onClick = { picker.launch("image/*") }) {
            Text(if (sid in heroes) "Change hero photo" else "Add hero photo")
        }
        if (sid in heroes) {
            TextButton(enabled = !busy, onClick = {
                busy = true
                message = "Removing..."
                SeriesAdmin.removeHero(sid) { ok, err -> finished(ok, err, "Cover is used again.") }
            }) { Text("Remove") }
        }
    }
    message?.let { Text(it, color = look.textSecondary, fontSize = 12.sp) }
}

@Composable
private fun GroupEditorRow(
    group: SeriesGroup,
    canUp: Boolean,
    canDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit
) {
    val look = LocalAppLook.current
    val cover = rememberCover(group)
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PosterImage(
                miniThumbnail = cover.mini,
                fileId = cover.fileId,
                modifier = Modifier.size(width = 44.dp, height = 62.dp),
                targetPx = 240,
                corner = LocalAppLook.current.scaled(8.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    group.title,
                    color = look.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = nameLines(2),
                    overflow = TextOverflow.Ellipsis
                )
                Text(groupSubtitle(group), color = look.textSecondary, fontSize = 12.sp, maxLines = 1)
            }
            IconChip(Icons.Filled.KeyboardArrowUp, "Move up", canUp, onUp)
            Spacer(Modifier.width(4.dp))
            IconChip(Icons.Filled.KeyboardArrowDown, "Move down", canDown, onDown)
            Spacer(Modifier.width(4.dp))
            IconChip(Icons.Filled.Close, "Remove", true, onRemove)
        }
    }
}

@Composable
private fun GroupAddRow(group: SeriesGroup, canAdd: Boolean, onAdd: () -> Unit) {
    val look = LocalAppLook.current
    val cover = rememberCover(group)
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PosterImage(
                miniThumbnail = cover.mini,
                fileId = cover.fileId,
                modifier = Modifier.size(width = 44.dp, height = 62.dp),
                targetPx = 240,
                corner = LocalAppLook.current.scaled(8.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    group.title,
                    color = look.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = nameLines(2),
                    overflow = TextOverflow.Ellipsis
                )
                Text(groupSubtitle(group), color = look.textSecondary, fontSize = 12.sp, maxLines = 1)
            }
            IconChip(Icons.Filled.Add, "Add", canAdd, onAdd)
        }
    }
}

/** Pick which episodes appear in Latest episodes, in what order, and set their S/E labels. */
@Composable
fun AdminLatestEditor(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalAppLook.current
    val series by SeriesRepository.series.collectAsState()
    val home by SeriesRepository.home.collectAsState()
    val badges by SeriesRepository.badges.collectAsState()
    val channelState by ChannelRepository.state.collectAsState()
    val scope = rememberCoroutineScope()

    val selected = remember { mutableStateListOf<Long>() }
    val itemsById = remember { mutableStateMapOf<Long, MediaItem>() }
    var loaded by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pickGroup by remember { mutableStateOf<SeriesGroup?>(null) }
    var pickItems by remember { mutableStateOf<List<MediaItem>?>(null) }

    val epMap = remember(series) {
        val map = HashMap<Long, Pair<SeriesGroup, Int>>()
        for (g in series) {
            for ((i, id) in g.episodeIds.withIndex()) {
                map[id] = Pair(g, i)
            }
        }
        map
    }

    LaunchedEffect(series, home.latest) {
        if (!loaded && series.isNotEmpty()) {
            val configured = home.latest
            val ids = if (configured != null) {
                configured
            } else {
                val ready = channelState as? ChannelState.Ready
                ready?.items
                    ?.filter { it.isVideo && epMap.containsKey(it.messageId) }
                    ?.take(12)
                    ?.map { it.messageId }
                    ?: emptyList()
            }
            selected.clear()
            selected.addAll(ids)
            loaded = true
        }
    }

    LaunchedEffect(selected.toList()) {
        val missing = selected.filter { !itemsById.containsKey(it) }
        if (missing.isNotEmpty()) {
            ChannelRepository.fetchByIds(missing) { list ->
                for (item in list) {
                    itemsById[item.messageId] = item
                }
            }
        }
    }

    val group = pickGroup
    LaunchedEffect(group) {
        pickItems = null
        if (group != null) {
            ChannelRepository.fetchByIds(group.episodeIds) { list -> pickItems = list }
        }
    }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        ScreenTopBar(
            title = if (group == null) "Latest episodes" else group.title,
            onBack = { if (group == null) onBack() else pickGroup = null }
        )
        Spacer(Modifier.height(10.dp))

        if (group == null) {
            Text(
                "Pick the episodes to show in Latest episodes. The first one is the first card.",
                color = look.textSecondary,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    selected.size.toString() + " episodes",
                    color = look.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                SavePill(label = "Save", enabled = selected.size <= MAX_LATEST, saving = saving) {
                    saving = true
                    error = null
                    val ids = selected.toList()
                    HomeAdmin.saveLatest(ids) { ok, err ->
                        scope.launch {
                            saving = false
                            if (ok) {
                                SeriesRepository.setHomeLocal(HomeConfig(SeriesRepository.home.value.featured, ids))
                                SeriesAdmin.refreshLater()
                                onBack()
                            } else {
                                error = err ?: "Failed to save."
                            }
                        }
                    }
                }
            }
            val e = error
            if (e != null) {
                Text(e, color = androidx.compose.material3.MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
            Spacer(Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().rubberBand(),
                contentPadding = PaddingValues(bottom = 110.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "selectedTitle") { SectionLabel("Selected") }
                if (selected.isEmpty()) {
                    item(key = "noneSelected") {
                        Text("Nothing selected. Add episodes below.", color = look.textSecondary, fontSize = 13.sp)
                    }
                }
                itemsIndexed(selected.toList(), key = { _, id -> "s_" + id }) { index, id ->
                    val item = itemsById[id]
                    val pair = epMap[id]
                    LatestEditorRow(
                        messageId = id,
                        item = item,
                        groupTitle = pair?.first?.title ?: "Video",
                        episodeIndex = pair?.second ?: 0,
                        badge = badges[id],
                        canUp = index > 0,
                        canDown = index < selected.lastIndex,
                        onUp = { selected.add(index - 1, selected.removeAt(index)) },
                        onDown = { selected.add(index + 1, selected.removeAt(index)) },
                        onRemove = { selected.removeAt(index) }
                    )
                }
                item(key = "addTitle") { SectionLabel("Add episodes from a group") }
                if (series.isEmpty()) {
                    item(key = "noGroups") {
                        Text("Create a group first.", color = look.textSecondary, fontSize = 13.sp)
                    }
                }
                items(series, key = { "g_" + it.id }) { g ->
                    GroupAddRow(group = g, canAdd = true) { pickGroup = g }
                }
            }
        } else {
            val list = pickItems
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().rubberBand(),
                contentPadding = PaddingValues(bottom = 110.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (list == null) {
                    item(key = "loading") {
                        Text("Loading...", color = look.textSecondary, fontSize = 13.sp)
                    }
                } else {
                    itemsIndexed(list, key = { _, it -> "p_" + it.messageId }) { index, item ->
                        val already = selected.contains(item.messageId)
                        PickEpisodeRow(
                            item = item,
                            index = index,
                            badge = badges[item.messageId],
                            already = already,
                            canAdd = selected.size < MAX_LATEST
                        ) {
                            if (already) {
                                selected.remove(item.messageId)
                            } else {
                                selected.add(item.messageId)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LatestEditorRow(
    messageId: Long,
    item: MediaItem?,
    groupTitle: String,
    episodeIndex: Int,
    badge: EpisodeBadge?,
    canUp: Boolean,
    canDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit
) {
    val look = LocalAppLook.current
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (item != null) {
                ThumbnailImage(miniThumbnail = item.miniThumbnail, thumbnailFileId = item.thumbnailFileId)
            } else {
                Box(modifier = Modifier.size(64.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    groupTitle,
                    color = look.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = nameLines(1),
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    (badge?.label() ?: ("EP " + (episodeIndex + 1))),
                    color = look.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1
                )
                AdminBadgeButton(messageId = messageId, badge = badge)
            }
            IconChip(Icons.Filled.KeyboardArrowUp, "Move up", canUp, onUp)
            Spacer(Modifier.width(4.dp))
            IconChip(Icons.Filled.KeyboardArrowDown, "Move down", canDown, onDown)
            Spacer(Modifier.width(4.dp))
            IconChip(Icons.Filled.Close, "Remove", true, onRemove)
        }
    }
}

@Composable
private fun PickEpisodeRow(
    item: MediaItem,
    index: Int,
    badge: EpisodeBadge?,
    already: Boolean,
    canAdd: Boolean,
    onToggle: () -> Unit
) {
    val look = LocalAppLook.current
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ThumbnailImage(miniThumbnail = item.miniThumbnail, thumbnailFileId = item.thumbnailFileId)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    (badge?.label() ?: ("EP " + (index + 1))),
                    color = look.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    item.caption.ifBlank { "Episode " + (index + 1) },
                    color = look.text,
                    fontSize = 14.sp,
                    maxLines = nameLines(2),
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (already) {
                IconChip(Icons.Filled.Close, "Remove", true, onToggle)
            } else {
                IconChip(Icons.Filled.Add, "Add", canAdd, onToggle)
            }
        }
    }
}
