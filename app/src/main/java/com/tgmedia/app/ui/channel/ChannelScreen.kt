package com.tgmedia.app.ui.channel

import com.tgmedia.app.ui.nameLines
import com.tgmedia.app.ui.theme.LocalAppLook
import com.tgmedia.app.ui.components.glassSurface
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgmedia.app.config.AdminChecker
import com.tgmedia.app.config.AdminEditAction
import com.tgmedia.app.ui.components.pressable
import com.tgmedia.app.ui.components.pressableCard
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.config.AdminGroupBar
import com.tgmedia.app.config.DeletedTab
import com.tgmedia.app.config.AdminGroupButton
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.config.MediaOverride
import com.tgmedia.app.series.GroupSelection
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.ChannelState
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.telegram.TelegramAuth
import com.tgmedia.app.ui.series.SeriesCard
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

@Composable
fun ChannelScreen(
    modifier: Modifier = Modifier,
    onPlayVideo: (fileId: Int) -> Unit,
    onSaveOffline: (fileId: Int, sizeBytes: Long, title: String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSeries: (seriesId: String) -> Unit
) {
    val state by ChannelRepository.state.collectAsState()
    val series by SeriesRepository.series.collectAsState()
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    val adminTab by GroupSelection.tab.collectAsState()
    // Null outside the admin app, which has no tabs.
    val tab = if (isAdmin) adminTab else null

    LaunchedEffect(Unit) {
        if (ChannelRepository.state.value !is ChannelState.Ready) ChannelRepository.connect()
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val title = (state as? ChannelState.Ready)?.title ?: "TG Media"
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = {
                ChannelRepository.connect()
                ConfigRepository.refresh()
                SeriesRepository.refresh()
            }) { Text("Refresh") }
            AdminGroupButton()
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "Settings")
            }
            var confirmLogout by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            TextButton(onClick = { confirmLogout = true }) { Text("Logout") }
            if (confirmLogout) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirmLogout = false },
                    title = { Text("Log out?") },
                    text = { Text("Downloaded videos will be removed from this phone.") },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmLogout = false
                            TelegramAuth.logout()
                        }) { Text("Logout") }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmLogout = false }) { Text("Cancel") }
                    }
                )
            }
        }

        if (state is ChannelState.Ready) {
            SearchBox()
            if (tab != null) AdminTabBar(tab)
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val s = state) {
                is ChannelState.Idle, is ChannelState.Loading -> CenterBox { CircularProgressIndicator() }
                is ChannelState.NotFound -> CenterBox {
                    Text("Channel not found. The channel name in this build may be wrong.")
                }
                is ChannelState.NotMember -> CenterBox {
                    Text("You must be a member of the channel to view its media. Join the channel in Telegram, then tap Refresh.")
                }
                is ChannelState.Failed -> CenterBox {
                    Text(s.message, color = MaterialTheme.colorScheme.error)
                }
                is ChannelState.Ready -> when (tab) {
                    1 -> QualityTab(s.query, series, onPlayVideo)
                    2 -> MainGroupTab(s.query, series, onOpenSeries)
                    3 -> DeletedTab(s.query)
                    else -> ReadyList(s, series, tab == 0, onPlayVideo, onSaveOffline, onOpenSeries)
                }
            }
        }

        AdminGroupBar()
    }
}

@Composable
private fun SearchBox() {
    var text by remember { mutableStateOf((ChannelRepository.state.value as? ChannelState.Ready)?.query ?: "") }
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(text) {
        delay(500)
        val activeQuery = (ChannelRepository.state.value as? ChannelState.Ready)?.query ?: ""
        if (text != activeQuery) ChannelRepository.search(text)
    }

    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        placeholder = { Text("Search in this channel") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (text.isNotEmpty()) {
                IconButton(onClick = {
                    text = ""
                    focusManager.clearFocus()
                }) {
                    Icon(Icons.Filled.Clear, contentDescription = "Clear")
                }
            }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .focusRequester(focusRequester)
    )
}

@Composable
private fun CenterBox(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun ReadyList(
    s: ChannelState.Ready,
    series: List<SeriesGroup>,
    // The admin's "All videos" tab: only videos with no quality and no group.
    untouchedOnly: Boolean,
    onPlayVideo: (fileId: Int) -> Unit,
    onSaveOffline: (fileId: Int, sizeBytes: Long, title: String) -> Unit,
    onOpenSeries: (seriesId: String) -> Unit
) {
    val overrides by ConfigRepository.overrides.collectAsState()
    val selecting by GroupSelection.active.collectAsState()

    // Videos that belong to a group are hidden from the main list (they still show up in search).
    val grouped = remember(series) { series.flatMap { it.episodeIds }.toHashSet() }
    val picking = com.tgmedia.app.series.GroupSelection.active.collectAsState().value
    val hidden by SeriesRepository.hidden.collectAsState()
    val visible = s.items.filter {
        it.messageId !in hidden && !com.tgmedia.app.series.QualityStore.isCopy(it.messageId) &&
            if (untouchedOnly) {
                it.messageId !in grouped && it.messageId !in com.tgmedia.app.series.QualityStore.sets
            } else {
                picking || s.query.isNotEmpty() || it.messageId !in grouped
            }
    }
    val visibleSeries = if (!untouchedOnly && s.query.isEmpty() && !selecting) series else emptyList()

    if (visible.isEmpty() && visibleSeries.isEmpty()) {
        if (!s.endReached && s.error == null) {
            LaunchedEffect(s.items.size, s.loadingMore) {
                if (!s.loadingMore) ChannelRepository.loadMore()
            }
        }
        CenterBox {
            if (s.endReached) {
                Text(
                    when {
                        s.query.isNotEmpty() -> "No results for \"" + s.query + "\""
                        untouchedOnly -> "Nothing left to organize."
                        else -> "No photos or videos in this channel yet."
                    }
                )
            } else if (s.error != null) {
                Text(s.error, color = MaterialTheme.colorScheme.error)
            } else {
                CircularProgressIndicator()
            }
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().rubberBand(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (s.protectedContent) {
            item {
                Text(
                    "This channel restricts saving content. Downloads will be disabled.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        if (s.query.isNotEmpty()) {
            item {
                Text(
                    "Found " + visible.size + " result(s) so far for \"" + s.query + "\"",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        items(visibleSeries, key = { "series_" + it.id }) { g ->
            SeriesCard(g) { onOpenSeries(g.id) }
        }
        itemsIndexed(visible, key = { _, it -> it.messageId }) { index, item ->
            MediaRow(item, overrides[item.messageId], onPlayVideo, onSaveOffline)
            if (index == visible.lastIndex && !s.endReached) {
                LaunchedEffect(s.items.size, s.query) { ChannelRepository.loadMore() }
            }
        }
        item {
            Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                if (s.loadingMore) {
                    CircularProgressIndicator()
                } else if (s.error != null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(s.error, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { ChannelRepository.loadMore() }) { Text("Retry") }
                    }
                } else if (s.endReached) {
                    Text("End of list", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun MediaRow(
    item: MediaItem,
    ov: MediaOverride?,
    onPlayVideo: (fileId: Int) -> Unit,
    onSaveOffline: (fileId: Int, sizeBytes: Long, title: String) -> Unit
) {
    val isPlayableVideo = item.isVideo && item.videoFileId != 0
    val displayTitle = ov?.title?.takeIf { it.isNotBlank() } ?: item.caption
    val customThumbId = ov?.thumbnailFileId ?: 0
    val selecting by GroupSelection.active.collectAsState()
    val selectedIds by GroupSelection.selected.collectAsState()
    val pickIndex = selectedIds.indexOf(item.messageId)

    var base = Modifier.fillMaxWidth() as Modifier
    if (isPlayableVideo) {
        if (selecting) {
            base = base.pressableCard { GroupSelection.toggle(item.messageId) }
        } else {
            base = base.pressableCard { onPlayVideo(item.videoFileId) }
        }
    }
    Box(modifier = base.glassSurface(LocalAppLook.current.radius)) {
        Row(modifier = Modifier.padding(12.dp)) {
            if (selecting && isPlayableVideo) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Checkbox(
                        checked = pickIndex >= 0,
                        onCheckedChange = { GroupSelection.toggle(item.messageId) }
                    )
                    if (pickIndex >= 0) {
                        Text("#" + (pickIndex + 1), style = MaterialTheme.typography.labelSmall)
                    }
                }
                Spacer(Modifier.width(8.dp))
            }
            ThumbnailImage(
                miniThumbnail = if (customThumbId != 0) null else item.miniThumbnail,
                thumbnailFileId = if (customThumbId != 0) customThumbId else item.thumbnailFileId
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                val kind = if (item.isVideo) "VIDEO " + formatDuration(item.durationSec) else "PHOTO"
                Text(kind, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                if (displayTitle.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(displayTitle, maxLines = nameLines(2), overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(4.dp))
                val size = if (item.sizeBytes > 0) " | " + formatSize(item.sizeBytes) else ""
                Text(
                    formatDate(item.date) + size,
                    style = MaterialTheme.typography.bodySmall
                )
                if (!selecting) {
                    AdminEditAction(messageId = item.messageId, currentTitle = displayTitle)
                }
                if (isPlayableVideo && !selecting) {
                    Spacer(Modifier.height(4.dp))
                    Row {
                        Text("Tap to play", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(16.dp))
                        TextButton(onClick = {
                            onSaveOffline(item.videoFileId, item.sizeBytes, displayTitle.ifBlank { "Video" })
                        }) { Text("Save offline") }
                    }
                }
            }
        }
    }
}

private fun formatDate(seconds: Int): String {
    val f = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    return f.format(Date(seconds.toLong() * 1000L))
}

private fun formatDuration(sec: Int): String {
    val m = sec / 60
    val s = sec % 60
    return String.format("%d:%02d", m, s)
}

private fun formatSize(bytes: Long): String {
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        bytes >= gb -> String.format("%.2f GB", bytes / gb)
        bytes >= mb -> String.format("%.1f MB", bytes / mb)
        else -> String.format("%.0f KB", bytes / kb)
    }
}
