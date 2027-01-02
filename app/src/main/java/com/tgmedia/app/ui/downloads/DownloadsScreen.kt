package com.tgmedia.app.ui.downloads

import com.tgmedia.app.ui.components.EmptyState
import androidx.compose.material.icons.filled.Download
import com.tgmedia.app.ui.components.LocalBarSpace
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material.icons.filled.Close
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.Delete
import kotlinx.coroutines.delay
import androidx.compose.runtime.rememberUpdatedState
import android.os.SystemClock
import com.tgmedia.app.downloads.groupEntries
import com.tgmedia.app.downloads.displayName
import com.tgmedia.app.ui.components.glassGloss
import com.tgmedia.app.ui.components.glassChip
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.downloads.DownloadEntry
import com.tgmedia.app.downloads.DownloadManager
import com.tgmedia.app.downloads.DownloadState
import com.tgmedia.app.downloads.formatBytes
import com.tgmedia.app.downloads.groupKeyFor
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.ui.components.GlassCard
import com.tgmedia.app.ui.components.TouchKind
import com.tgmedia.app.ui.components.glassPressable
import com.tgmedia.app.ui.components.pressable
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.ui.theme.LocalAppLook

private class DoneGroup(val key: String, val title: String, val items: List<DownloadEntry>)

/** Download tab: storage, running downloads with Pause/Start/Cancel, and the finished groups. */
@Composable
fun DownloadsScreen(onOpenGroup: (String) -> Unit, modifier: Modifier = Modifier, onBrowse: () -> Unit = {}) {
    val look = LocalAppLook.current
    val entries by DownloadManager.entries.collectAsState()
    val series by SeriesRepository.series.collectAsState()
    val wifiOnly by DownloadManager.wifiOnly.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var confirmCancelAll by remember { mutableStateOf(false) }
    var confirmDeleteDone by remember { mutableStateOf(false) }
    var deleteMenuOpen by remember { mutableStateOf(false) }
    // Multiple select: which group cards are ticked.
    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    // The groups waiting for a delete confirmation.
    var confirmGroups by remember { mutableStateOf<Set<String>?>(null) }
    BackHandler(enabled = selecting) {
        selecting = false
        picked = emptySet()
    }
    // Phase 3: Cancel on an active download now asks first; this holds which one, if any.
    var confirmCancelFor by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(Unit) { DownloadManager.refreshAll() }

    val active = DownloadManager.sortedForDisplay(entries.filter { it.state != DownloadState.Done })
    val done = entries.filter { it.state == DownloadState.Done }
    val groups = remember(done, series) {
        val order = LinkedHashMap<String, ArrayList<DownloadEntry>>()
        val titles = HashMap<String, String>()
        for (e in done) {
            val (key, title) = groupKeyFor(e, series)
            order.getOrPut(key) { ArrayList() }.add(e)
            titles[key] = title
        }
        order.map { (key, list) -> DoneGroup(key, titles[key] ?: "Group", groupEntries(key, list, series)) }
    }
    val used = entries.sumOf { it.downloadedBytes }
    val free = remember { DownloadManager.freeBytes() }
    val total = used + free

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .glassPressable(look.radius + 4.dp, TouchKind.TopBar)
                .padding(start = 18.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Downloads",
                color = look.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Box {
                Box(
                    modifier = Modifier.size(48.dp).pressable { menuOpen = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Menu", tint = look.text)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Cancel all downloads") },
                        onClick = {
                            menuOpen = false
                            confirmCancelAll = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Pause all downloads") },
                        onClick = {
                            menuOpen = false
                            DownloadManager.pauseAll()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Resume all downloads") },
                        onClick = {
                            menuOpen = false
                            DownloadManager.resumeAll()
                        }
                    )
                    // Phase 4: while on, a running download is queued instead of using mobile
                    // data, and resumes by itself the moment Wi-Fi is back - no extra tap needed.
                    DropdownMenuItem(
                        text = { Text(if (wifiOnly) "Wi-Fi only: On" else "Wi-Fi only: Off") },
                        onClick = {
                            menuOpen = false
                            DownloadManager.setWifiOnly(!wifiOnly)
                        }
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().rubberBand(),
            contentPadding = PaddingValues(bottom = 24.dp + LocalBarSpace.current),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "storage") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Storage",
                                color = look.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                formatBytes(used) + " of " + formatBytes(total) + " used",
                                color = look.textSecondary,
                                fontSize = 14.sp
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        ProgressBar(
                            fraction = if (total > 0L) used.toFloat() / total.toFloat() else 0f,
                            height = 8.dp
                        )
                    }
                }
            }

            if (active.isNotEmpty()) {
                item(key = "activeTitle") { Heading("Active") }
                items(active, key = { "a_" + it.messageId }) { e ->
                    ActiveCard(e) { confirmCancelFor = e.messageId }
                }
            }

            item(key = "doneTitle") {
                val chosen = groups.filter { it.key in picked }.map { it.key }.toSet()
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f)) {
                        Heading(if (selecting) chosen.size.toString() + " selected" else "Downloaded")
                    }
                    if (selecting) {
                        TextButton(enabled = chosen.isNotEmpty(), onClick = { confirmGroups = chosen }) {
                            Text("Delete")
                        }
                        Box(
                            modifier = Modifier.size(48.dp).pressable {
                                selecting = false
                                picked = emptySet()
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Stop selecting", tint = look.text)
                        }
                    } else if (done.isNotEmpty()) {
                        Box {
                            Box(
                                modifier = Modifier.size(48.dp).pressable { deleteMenuOpen = true },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "Downloaded menu", tint = look.text)
                            }
                            DropdownMenu(expanded = deleteMenuOpen, onDismissRequest = { deleteMenuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Multiple select") },
                                    onClick = {
                                        deleteMenuOpen = false
                                        picked = emptySet()
                                        selecting = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete all downloads") },
                                    onClick = {
                                        deleteMenuOpen = false
                                        confirmDeleteDone = true
                                    }
                                )
                            }
                        }
                    }
                }
            }
            if (groups.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        icon = Icons.Filled.Download,
                        message = "Nothing downloaded yet. Tap Download on an episode and it will show up here.",
                        action = "Browse videos",
                        onAction = onBrowse
                    )
                }
            }
            items(groups, key = { "d_" + it.key }) { g ->
                DoneCard(
                    group = g,
                    selecting = selecting,
                    selected = g.key in picked,
                    onDelete = { confirmGroups = setOf(g.key) }
                ) {
                    if (selecting) {
                        picked = if (g.key in picked) picked - g.key else picked + g.key
                    } else {
                        onOpenGroup(g.key)
                    }
                }
            }
        }
    }

    val asked = confirmGroups
    if (asked != null) {
        val targets = groups.filter { it.key in asked }
        val episodes = targets.sumOf { it.items.size }
        AlertDialog(
            onDismissRequest = { confirmGroups = null },
            title = {
                Text(
                    if (targets.size == 1) "Delete " + targets[0].title + "?"
                    else "Delete " + targets.size + " groups?"
                )
            },
            text = { Text(episodes.toString() + " downloaded video(s) will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    DownloadManager.removeMessages(targets.flatMap { g -> g.items.map { it.messageId } }.toSet())
                    confirmGroups = null
                    selecting = false
                    picked = emptySet()
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmGroups = null }) { Text("Cancel") }
            }
        )
    }

    if (confirmCancelAll) {
        AlertDialog(
            onDismissRequest = { confirmCancelAll = false },
            title = { Text("Cancel all downloads?") },
            text = { Text("Every unfinished download will be stopped and removed. Downloaded videos stay.") },
            confirmButton = {
                TextButton(onClick = {
                    DownloadManager.cancelAll()
                    confirmCancelAll = false
                }) { Text("Confirm") }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancelAll = false }) { Text("Keep") }
            }
        )
    }

    if (confirmDeleteDone) {
        AlertDialog(
            onDismissRequest = { confirmDeleteDone = false },
            title = { Text("Delete all downloads?") },
            text = { Text("All downloaded videos will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    DownloadManager.removeDownloaded()
                    confirmDeleteDone = false
                }) { Text("Confirm") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteDone = false }) { Text("Cancel") }
            }
        )
    }

    val pendingCancelId = confirmCancelFor
    if (pendingCancelId != null) {
        AlertDialog(
            onDismissRequest = { confirmCancelFor = null },
            title = { Text("Cancel this download?") },
            text = { Text("Any part already downloaded will be removed and this item will leave the list.") },
            confirmButton = {
                TextButton(onClick = {
                    DownloadManager.cancel(pendingCancelId)
                    confirmCancelFor = null
                }) { Text("Cancel download") }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancelFor = null }) { Text("Keep") }
            }
        )
    }
}

@Composable
private fun Heading(text: String) {
    val look = LocalAppLook.current
    Text(
        text,
        color = look.text,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 6.dp)
    )
}

@Composable
private fun ProgressBar(fraction: Float, height: Dp) {
    val look = LocalAppLook.current
    val animated by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(800, easing = LinearEasing),
        label = "progress"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(look.text.copy(alpha = 0.12f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animated)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(look.accent)
        )
    }
}

@Composable
private fun ActionPill(label: String, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalAppLook.current
    Box(
        modifier = modifier
            .height(40.dp)
            .pressable(onClick = onClick)
            .clip(CircleShape)
            .then(
                if (primary) Modifier.background(look.accent).glassGloss(999.dp)
                else Modifier.glassChip(999.dp, look.text.copy(alpha = 0.12f))
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (primary) look.onAccent else look.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/** Bytes per second over the last three seconds, or null until the first second has passed. */
@Composable
private fun downloadSpeed(entry: DownloadEntry): Long? {
    val bytes by rememberUpdatedState(entry.downloadedBytes)
    var speed by remember(entry.messageId) { mutableStateOf<Long?>(null) }
    val running = entry.state == DownloadState.Running
    LaunchedEffect(entry.messageId, running) {
        speed = null
        if (!running) return@LaunchedEffect
        val samples = ArrayDeque<Pair<Long, Long>>()
        samples.add(SystemClock.elapsedRealtime() to bytes)
        while (true) {
            delay(1000)
            val now = SystemClock.elapsedRealtime()
            samples.add(now to bytes)
            if (samples.size > 4) samples.removeFirst()
            val (time, start) = samples.first()
            speed = ((bytes - start) * 1000 / (now - time).coerceAtLeast(1L)).coerceAtLeast(0L)
        }
    }
    return speed
}

private fun speedText(bytesPerSecond: Long): String =
    if (bytesPerSecond < 1024L * 1024) {
        (bytesPerSecond / 1024).toString() + " KB/s"
    } else {
        String.format("%.1f MB/s", bytesPerSecond / (1024.0 * 1024.0))
    }

@Composable
private fun ActiveCard(entry: DownloadEntry, onRequestCancel: () -> Unit) {
    val look = LocalAppLook.current
    val percent = (entry.progress * 100f).toInt()
    val speed = downloadSpeed(entry)
    val wifiOnly by DownloadManager.wifiOnly.collectAsState()
    val status = when {
        // Phase 2: a stale entry (saved before this update, or whose file no longer matches) can
        // only be removed and saved again - trying to resume it could grab the wrong video.
        entry.needsRedownload -> "Needs re-download"
        entry.state == DownloadState.Failed -> entry.failReason ?: "Failed"
        entry.state == DownloadState.Queued ->
            if (wifiOnly && DownloadManager.isWaitingForWifi()) "Waiting for Wi-Fi" else "Waiting for a download slot"
        entry.state == DownloadState.Running ->
            percent.toString() + "%" + (speed?.let { " · " + speedText(it) } ?: "")
        entry.state == DownloadState.Paused -> percent.toString() + "% (paused)"
        entry.state == DownloadState.Cancelled -> "Cancelled"
        else -> "Downloaded"
    }

    val waiting = entry.state == DownloadState.Queued && entry.downloadedBytes == 0L

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SavedThumb(entry)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    val badges by SeriesRepository.badges.collectAsState()
                    Text(
                        (entry.groupTitle?.let { it + " · " } ?: "") +
                            entry.displayName(badges[entry.videoId], null),
                        color = look.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(status, color = look.textSecondary, fontSize = 12.sp)
                    if (!waiting && entry.sizeBytes > 0L && entry.state != DownloadState.Cancelled) {
                        Text(
                            formatBytes(entry.downloadedBytes) + " of " + formatBytes(entry.sizeBytes),
                            color = look.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
                if (waiting) {
                    Spacer(Modifier.width(8.dp))
                    ActionPill("Cancel", false, Modifier.width(84.dp), onRequestCancel)
                }
            }
            if (waiting) return@Column
            Spacer(Modifier.height(10.dp))
            ProgressBar(fraction = entry.progress, height = 5.dp)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when (entry.state) {
                    DownloadState.Running -> {
                        ActionPill("Pause", true, Modifier.weight(1f)) { DownloadManager.pause(entry.messageId) }
                        ActionPill("Cancel", false, Modifier.weight(1f), onRequestCancel)
                    }
                    DownloadState.Paused -> {
                        ActionPill("Start", true, Modifier.weight(1f)) { DownloadManager.start(entry.messageId) }
                        ActionPill("Cancel", false, Modifier.weight(1f), onRequestCancel)
                    }
                    DownloadState.Queued -> {
                        ActionPill("Cancel", false, Modifier.weight(1f), onRequestCancel)
                    }
                    DownloadState.Cancelled, DownloadState.Failed -> {
                        ActionPill("Start", true, Modifier.weight(1f)) { DownloadManager.start(entry.messageId) }
                        ActionPill("Remove", false, Modifier.weight(1f), onRequestCancel)
                    }
                    DownloadState.Done -> {
                    }
                }
            }
        }
    }
}

@Composable
private fun DoneCard(
    group: DoneGroup,
    selecting: Boolean,
    selected: Boolean,
    onDelete: () -> Unit,
    onClick: () -> Unit
) {
    val look = LocalAppLook.current
    val first = group.items.firstOrNull()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassPressable(look.radius, TouchKind.Card, onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SavedThumb(first)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                group.title,
                color = look.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val n = group.items.size
            Text(
                n.toString() + (if (n == 1) " episode" else " episodes"),
                color = look.textSecondary,
                fontSize = 12.sp
            )
        }
        Spacer(Modifier.width(8.dp))
        if (selecting) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onClick() },
                colors = CheckboxDefaults.colors(checkedColor = look.accent, checkmarkColor = look.onAccent)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .pressable(onClick = onDelete)
                    .clip(CircleShape)
                    .background(look.text.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = look.text, modifier = Modifier.size(20.dp))
            }
        }
    }
}
