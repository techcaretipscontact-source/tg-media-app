package com.tgmedia.app.ui.series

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgmedia.app.config.AdminBadgeButton
import com.tgmedia.app.config.AdminEditAction
import com.tgmedia.app.config.AdminSeriesActions
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.config.MediaOverride
import com.tgmedia.app.series.EpisodeBadge
import com.tgmedia.app.series.GroupKind
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.channel.ThumbnailImage
import com.tgmedia.app.ui.components.pressable
import com.tgmedia.app.ui.components.pressableCard
import com.tgmedia.app.ui.components.rubberBand

@Composable
fun SeriesCard(series: SeriesGroup, onClick: () -> Unit) {
    val overrides by ConfigRepository.overrides.collectAsState()
    var first by remember(series.id) { mutableStateOf<MediaItem?>(null) }

    LaunchedEffect(series.id, series.coverFileId) {
        if (series.coverFileId == 0) {
            val firstId = series.episodeIds.firstOrNull()
            if (firstId != null) {
                ChannelRepository.fetchByIds(listOf(firstId)) { list -> first = list.firstOrNull() }
            }
        }
    }

    val firstItem = first
    val firstOverrideThumb = if (firstItem != null) (overrides[firstItem.messageId]?.thumbnailFileId ?: 0) else 0
    val coverId = when {
        series.coverFileId != 0 -> series.coverFileId
        firstOverrideThumb != 0 -> firstOverrideThumb
        else -> firstItem?.thumbnailFileId ?: 0
    }
    val mini = if (series.coverFileId != 0 || firstOverrideThumb != 0) null else firstItem?.miniThumbnail

    Card(modifier = Modifier.fillMaxWidth().pressableCard(onClick = onClick)) {
        Row(modifier = Modifier.padding(12.dp)) {
            ThumbnailImage(miniThumbnail = mini, thumbnailFileId = coverId)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    kindLabel(series) + " | " + series.episodeIds.size + " episodes",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(4.dp))
                Text(series.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun kindLabel(series: SeriesGroup): String = when (series.kind) {
    GroupKind.MOVIE -> "MOVIE"
    GroupKind.FANDUB -> "FANDUB"
    else -> "SERIES"
}

@Composable
fun SeriesScreen(
    seriesId: String,
    onBack: () -> Unit,
    onPlayEpisodes: (items: List<MediaItem>, startIndex: Int) -> Unit,
    onSaveOffline: (fileId: Int, sizeBytes: Long, title: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val allSeries by SeriesRepository.series.collectAsState()
    val overrides by ConfigRepository.overrides.collectAsState()
    val badges by SeriesRepository.badges.collectAsState()
    val series = allSeries.firstOrNull { it.id == seriesId }

    var episodes by remember(series?.episodeIds) { mutableStateOf<List<MediaItem>?>(null) }

    LaunchedEffect(series?.episodeIds) {
        val ids = series?.episodeIds
        if (ids != null) {
            ChannelRepository.fetchByIds(ids) { list -> episodes = list }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) { Text("Back") }
            Text(
                text = series?.title ?: "Group",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        if (series == null) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("This group no longer exists.")
            }
        } else {
            val list = episodes
            LazyColumn(
                modifier = Modifier.fillMaxSize().rubberBand(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            kindLabel(series) + " | " + series.episodeIds.size + " episodes",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        AdminSeriesActions(series = series, onDeleted = onBack)
                    }
                }
                if (list == null) {
                    item {
                        Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (list.isEmpty()) {
                    item {
                        Text("Could not load the episodes. Go back, tap Refresh and open the group again.")
                    }
                } else {
                    itemsIndexed(list, key = { _, ep -> ep.messageId }) { index, item ->
                        EpisodeRow(
                            index = index,
                            item = item,
                            ov = overrides[item.messageId],
                            badge = badges[item.messageId],
                            onClick = {
                                val playable = list.filter { it.isVideo && it.videoFileId != 0 }
                                val pos = playable.indexOfFirst { it.messageId == item.messageId }
                                if (pos >= 0) {
                                    onPlayEpisodes(playable, pos)
                                }
                            },
                            onSave = onSaveOffline
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(
    index: Int,
    item: MediaItem,
    ov: MediaOverride?,
    badge: EpisodeBadge?,
    onClick: () -> Unit,
    onSave: (fileId: Int, sizeBytes: Long, title: String) -> Unit
) {
    val title = ov?.title?.takeIf { it.isNotBlank() } ?: item.caption
    val customThumb = ov?.thumbnailFileId ?: 0
    val label = badge?.label() ?: ("EP " + (index + 1))
    Card(modifier = Modifier.fillMaxWidth().pressableCard(onClick = onClick)) {
        Row(modifier = Modifier.padding(12.dp)) {
            ThumbnailImage(
                miniThumbnail = if (customThumb != 0) null else item.miniThumbnail,
                thumbnailFileId = if (customThumb != 0) customThumb else item.thumbnailFileId
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    label + " | " + formatDuration(item.durationSec),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    title.ifBlank { "Episode " + (index + 1) },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                AdminEditAction(messageId = item.messageId, currentTitle = title)
                AdminBadgeButton(messageId = item.messageId, badge = badge)
                if (item.isVideo && item.videoFileId != 0) {
                    Text(
                        "Save offline",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .pressable { onSave(item.videoFileId, item.sizeBytes, title.ifBlank { "Video" }) }
                            .padding(vertical = 10.dp)
                    )
                }
            }
        }
    }
}

private fun formatDuration(sec: Int): String {
    val m = sec / 60
    val s = sec % 60
    return String.format("%d:%02d", m, s)
}
