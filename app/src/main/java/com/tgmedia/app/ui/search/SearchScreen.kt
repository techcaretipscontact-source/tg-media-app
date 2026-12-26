package com.tgmedia.app.ui.search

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.ChannelState
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.channel.ThumbnailImage
import com.tgmedia.app.ui.components.GlassIconButton
import com.tgmedia.app.ui.components.glassSurface
import com.tgmedia.app.ui.components.TouchKind
import com.tgmedia.app.ui.components.glassPressable
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.ui.series.SeriesCard
import com.tgmedia.app.ui.theme.LocalAppLook
import kotlinx.coroutines.delay

/** Search bar plus results: matching groups first, then matching videos from the channel. */
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onOpenSeries: (String) -> Unit,
    onPlayVideo: (fileId: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val look = LocalAppLook.current
    val state by ChannelRepository.state.collectAsState()
    val series by SeriesRepository.series.collectAsState()
    val overrides by ConfigRepository.overrides.collectAsState()
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query) {
        delay(400)
        ChannelRepository.search(query.trim())
    }

    val q = query.trim()
    val ready = state as? ChannelState.Ready

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassIconButton(onClick = onBack, size = 48.dp) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = look.text)
            }
            Spacer(Modifier.width(12.dp))
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .glassSurface(look.radius)
                    .background(look.text.copy(alpha = 0.06f), RoundedCornerShape(look.radius))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = look.textSecondary)
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("Search", color = look.textSecondary, fontSize = 16.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = look.text, fontSize = 16.sp),
                        cursorBrush = SolidColor(look.accent),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus)
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        if (q.isNotEmpty()) {
            val groups = series.filter { it.title.contains(q, ignoreCase = true) }
            val videos = ready?.items?.filter { it.isVideo && it.videoFileId != 0 && !com.tgmedia.app.series.QualityStore.isCopy(it.messageId) } ?: emptyList()
            LazyColumn(
                modifier = Modifier.fillMaxSize().rubberBand(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (groups.isNotEmpty()) {
                    item(key = "groupsTitle") {
                        Text("Series and movies", color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    items(groups, key = { "g_" + it.id }) { g ->
                        SeriesCard(g) { onOpenSeries(g.id) }
                    }
                }
                if (videos.isNotEmpty()) {
                    item(key = "videosTitle") {
                        Text("Videos", color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    items(videos, key = { "v_" + it.messageId }) { v ->
                        VideoRow(v, overrides[v.messageId]?.title, overrides[v.messageId]?.thumbnailFileId ?: 0) {
                            onPlayVideo(v.videoFileId)
                        }
                    }
                }
                if (ready != null && !ready.endReached) {
                    item(key = "more") {
                        LaunchedEffect(ready.items.size, ready.query) { ChannelRepository.loadMore() }
                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (groups.isEmpty() && videos.isEmpty()) {
                    item(key = "none") {
                        Text("No results", color = look.textSecondary, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoRow(item: MediaItem, overrideTitle: String?, overrideThumb: Int, onClick: () -> Unit) {
    val title = overrideTitle?.takeIf { it.isNotBlank() } ?: item.caption
    val look = LocalAppLook.current
    Box(modifier = Modifier.fillMaxWidth().glassPressable(look.radius, TouchKind.Card, onClick = onClick)) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ThumbnailImage(
                miniThumbnail = if (overrideThumb != 0) null else item.miniThumbnail,
                thumbnailFileId = if (overrideThumb != 0) overrideThumb else item.thumbnailFileId
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title.ifBlank { "Video" },
                    maxLines = nameLines(2),
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    formatDuration(item.durationSec),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

private fun formatDuration(sec: Int): String {
    val m = sec / 60
    val s = sec % 60
    return String.format("%d:%02d", m, s)
}
