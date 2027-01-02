package com.tgmedia.app.ui.channel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgmedia.app.config.AdminDeleteButton
import com.tgmedia.app.config.AdminEditAction
import com.tgmedia.app.config.AdminGroupCardActions
import com.tgmedia.app.config.AdminQualityButton
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.series.GroupSelection
import com.tgmedia.app.series.QualityStore
import com.tgmedia.app.series.QualityVariant
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.components.SegmentedControl
import com.tgmedia.app.ui.components.glassSurface
import com.tgmedia.app.ui.components.pressableCard
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.ui.nameLines
import com.tgmedia.app.ui.series.SeriesCard
import com.tgmedia.app.ui.theme.LocalAppLook

/** The four tabs under the search box of the admin's video page. */
@Composable
internal fun AdminTabBar(selected: Int) {
    SegmentedControl(
        options = listOf("All videos", "Quality", "Group", "Deleted"),
        selectedIndex = selected,
        onSelect = { GroupSelection.showTab(it) },
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
    )
}

/** Videos that have qualities and are not in a main group yet. One card is one video. */
@Composable
internal fun QualityTab(query: String, series: List<SeriesGroup>, onPlayVideo: (fileId: Int) -> Unit) {
    val sets = QualityStore.sets
    val hidden by SeriesRepository.hidden.collectAsState()
    val mains = remember(sets, series, hidden) {
        val grouped = series.flatMap { it.episodeIds }.toHashSet()
        sets.keys.filter { it !in grouped && it !in hidden }.sortedDescending()
    }
    // Fetched by id, so old videos show without scrolling through the channel.
    var items by remember { mutableStateOf<Map<Long, MediaItem>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(mains) {
        ChannelRepository.fetchByIds(mains) { found ->
            items = found.associateBy { it.messageId }
            loading = false
        }
    }
    val overrides by ConfigRepository.overrides.collectAsState()

    val shown = mains.filter { id ->
        if (query.isEmpty()) return@filter true
        val name = overrides[id]?.title.orEmpty() + " " + items[id]?.caption.orEmpty()
        name.contains(query.trim(), ignoreCase = true)
    }

    if (shown.isEmpty()) {
        EmptyTab(if (query.isEmpty()) "No videos waiting for a main group." else "No results.")
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().rubberBand(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(shown, key = { it }) { id ->
            val item = items[id]
            val title = overrides[id]?.title?.takeIf { it.isNotBlank() }
                ?: item?.caption?.ifBlank { null }
                ?: if (loading) "Loading..." else "Video " + id
            QualityCard(id, item, title, overrides[id]?.thumbnailFileId ?: 0, sets[id].orEmpty(), onPlayVideo)
        }
    }
}

@Composable
private fun QualityCard(
    id: Long,
    item: MediaItem?,
    title: String,
    customThumbId: Int,
    qualities: List<QualityVariant>,
    onPlayVideo: (fileId: Int) -> Unit
) {
    val selecting by GroupSelection.active.collectAsState()
    val selected by GroupSelection.selected.collectAsState()
    val pickIndex = selected.indexOf(id)
    val fileId = item?.videoFileId ?: 0

    var base: Modifier = Modifier.fillMaxWidth()
    if (selecting) {
        base = base.pressableCard { GroupSelection.toggle(id) }
    } else if (fileId != 0) {
        base = base.pressableCard { onPlayVideo(fileId) }
    }
    Box(modifier = base.glassSurface(LocalAppLook.current.radius)) {
        Row(modifier = Modifier.padding(12.dp)) {
            if (selecting) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Checkbox(checked = pickIndex >= 0, onCheckedChange = { GroupSelection.toggle(id) })
                    if (pickIndex >= 0) {
                        Text("#" + (pickIndex + 1), style = MaterialTheme.typography.labelSmall)
                    }
                }
                Spacer(Modifier.width(8.dp))
            }
            ThumbnailImage(
                miniThumbnail = if (customThumbId != 0) null else item?.miniThumbnail,
                thumbnailFileId = if (customThumbId != 0) customThumbId else item?.thumbnailFileId ?: 0
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    qualities.sortedBy { it.height }.joinToString { it.label },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(title, maxLines = nameLines(2), overflow = TextOverflow.Ellipsis)
                if (!selecting) {
                    Row {
                        AdminQualityButton(id)
                        AdminEditAction(messageId = id, currentTitle = title)
                    }
                    AdminDeleteButton(id)
                }
            }
        }
    }
}

/** The main groups, with their own name and cover. */
@Composable
internal fun MainGroupTab(query: String, series: List<SeriesGroup>, onOpenSeries: (seriesId: String) -> Unit) {
    val shown = series.filter { it.title.contains(query.trim(), ignoreCase = true) }
    if (shown.isEmpty()) {
        EmptyTab(if (query.isEmpty()) "No main groups yet." else "No results.")
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().rubberBand(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(shown, key = { it.id }) { g ->
            Column {
                SeriesCard(g) { onOpenSeries(g.id) }
                AdminGroupCardActions(g)
            }
        }
    }
}

@Composable
private fun EmptyTab(text: String) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text)
    }
}
