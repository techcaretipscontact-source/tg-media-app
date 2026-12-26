package com.tgmedia.app.ui.series

import com.tgmedia.app.ui.nameLines
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.series.GroupKind
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.channel.ThumbnailImage
import com.tgmedia.app.ui.components.TouchKind
import com.tgmedia.app.ui.components.glassPressable
import com.tgmedia.app.ui.theme.LocalAppLook

// Moved out of the old SeriesScreen.kt (now deleted - replaced by the Watch page) because
// SearchScreen and ChannelScreen still use this card to open a group.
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

    val look = LocalAppLook.current
    Box(modifier = Modifier.fillMaxWidth().glassPressable(look.radius, TouchKind.Card, onClick = onClick)) {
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
                Text(series.title, maxLines = nameLines(2), overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

internal fun kindLabel(series: SeriesGroup): String = when (series.kind) {
    GroupKind.MOVIE -> "MOVIE"
    GroupKind.FANDUB -> "FANDUB"
    else -> "SERIES"
}
