package com.tgmedia.app.ui.home

import com.tgmedia.app.ui.nameLines
import com.tgmedia.app.ui.components.glassGloss
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.series.EpisodeBadge
import com.tgmedia.app.series.GroupKind
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.components.PosterImage
import com.tgmedia.app.ui.components.TouchKind
import com.tgmedia.app.ui.components.glassPressable
import com.tgmedia.app.ui.components.pressable
import com.tgmedia.app.ui.components.pressableTile
import com.tgmedia.app.ui.theme.LocalAppLook
import java.util.concurrent.ConcurrentHashMap

/** The picture to show for a group: the admin's cover, or the first episode's thumbnail. */
data class CoverRef(val fileId: Int, val mini: ByteArray?)

private object FirstEpisodeCache {
    val items = ConcurrentHashMap<String, MediaItem>()
}

@Composable
fun rememberCover(group: SeriesGroup): CoverRef {
    val overrides by ConfigRepository.overrides.collectAsState()
    var first by remember(group.id) { mutableStateOf<MediaItem?>(FirstEpisodeCache.items[group.id]) }

    LaunchedEffect(group.id, group.coverFileId) {
        if (group.coverFileId == 0 && first == null) {
            val firstId = group.episodeIds.firstOrNull()
            if (firstId != null) {
                ChannelRepository.fetchByIds(listOf(firstId)) { list ->
                    val item = list.firstOrNull()
                    if (item != null) {
                        FirstEpisodeCache.items[group.id] = item
                        first = item
                    }
                }
            }
        }
    }

    if (group.coverFileId != 0) return CoverRef(group.coverFileId, null)
    val item = first ?: return CoverRef(0, null)
    val custom = overrides[item.messageId]?.thumbnailFileId ?: 0
    return if (custom != 0) CoverRef(custom, null) else CoverRef(item.thumbnailFileId, item.miniThumbnail)
}

/** One card in the Latest episodes row. */
data class LatestEntry(
    val group: SeriesGroup,
    val item: MediaItem,
    val index: Int,
    val badge: EpisodeBadge?
)

fun groupSubtitle(group: SeriesGroup): String {
    val n = group.episodeIds.size
    return when (group.kind) {
        GroupKind.MOVIE -> if (n > 1) "Movie | " + n + " parts" else "Movie"
        GroupKind.FANDUB -> "FanDub | " + n + (if (n == 1) " episode" else " episodes")
        else -> "Series | " + n + (if (n == 1) " episode" else " episodes")
    }
}

/** Big banner at the top. It cross-fades when the active featured card changes. */
@Composable
fun HeroSection(group: SeriesGroup?, categories: @Composable (Color) -> Unit) {
    val look = LocalAppLook.current
    val height = if (group != null) 340.dp else 130.dp

    Box(modifier = Modifier.fillMaxWidth().height(height)) {
        if (group != null) {
            Crossfade(
                targetState = group,
                animationSpec = tween(550),
                label = "heroImage",
                modifier = Modifier.fillMaxSize()
            ) { g ->
                val cover = rememberCover(g)
                PosterImage(
                    miniThumbnail = cover.mini,
                    fileId = cover.fileId,
                    modifier = Modifier.fillMaxSize(),
                    targetPx = 900
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.35f to Color.Black.copy(alpha = 0f),
                            1f to Color.Black.copy(alpha = 0.65f)
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(120.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.5f), Color.Black.copy(alpha = 0f))
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(60.dp)
                    .background(Brush.verticalGradient(listOf(look.bg.copy(alpha = 0f), look.bg)))
            )
            Crossfade(
                targetState = group,
                animationSpec = tween(450),
                label = "heroText",
                modifier = Modifier.fillMaxSize()
            ) { g ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 24.dp, end = 24.dp, bottom = 64.dp),
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        groupSubtitle(g),
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        g.title,
                        color = Color.White,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = nameLines(2),
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Box(modifier = Modifier.align(Alignment.TopStart).padding(top = 72.dp)) {
            categories(if (group != null) Color.White else look.text)
        }
    }
}

@Composable
fun CategoryRow(names: List<String>, selected: Int, color: Color, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier.padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        names.forEachIndexed { index, name ->
            val isSelected = index == selected
            Text(
                text = name,
                color = color.copy(alpha = if (isSelected) 1f else 0.65f),
                fontSize = 15.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier
                    .pressable { onSelect(index) }
                    .padding(horizontal = 8.dp, vertical = 10.dp)
            )
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    val look = LocalAppLook.current
    Text(
        text = text,
        color = look.text,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp)
    )
}

/** Swipeable glass cards. The one that is most in view becomes the hero. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FeaturedStrip(
    items: List<SeriesGroup>,
    resetKey: Any,
    onActiveChange: (Int) -> Unit,
    onOpen: (SeriesGroup) -> Unit,
    onPlay: (SeriesGroup) -> Unit
) {
    val listState = rememberLazyListState()
    val fling = rememberSnapFlingBehavior(listState)
    val active by remember(items) {
        derivedStateOf {
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            if (first == null) {
                0
            } else {
                val passed = if (listState.firstVisibleItemScrollOffset > first.size / 2) 1 else 0
                (first.index + passed).coerceIn(0, items.lastIndex)
            }
        }
    }

    LaunchedEffect(active) { onActiveChange(active) }
    LaunchedEffect(resetKey) { listState.scrollToItem(0) }

    LazyRow(
        state = listState,
        flingBehavior = fling,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        itemsIndexed(items, key = { _, g -> g.id }) { _, group ->
            FeaturedCard(
                group = group,
                modifier = Modifier.fillParentMaxWidth(0.76f),
                onOpen = { onOpen(group) },
                onPlay = { onPlay(group) }
            )
        }
    }
}

@Composable
private fun FeaturedCard(
    group: SeriesGroup,
    modifier: Modifier,
    onOpen: () -> Unit,
    onPlay: () -> Unit
) {
    val look = LocalAppLook.current
    val cover = rememberCover(group)
    Row(
        modifier = modifier
            .glassPressable(look.radius, TouchKind.Tile, onClick = onOpen)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PosterImage(
            miniThumbnail = cover.mini,
            fileId = cover.fileId,
            modifier = Modifier.size(width = 56.dp, height = 78.dp),
            targetPx = 300,
            corner = LocalAppLook.current.scaled(10.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                group.title,
                color = look.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = nameLines(2),
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(groupSubtitle(group), color = look.textSecondary, fontSize = 12.sp, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(44.dp)
                .pressable(onClick = onPlay)
                .clip(CircleShape)
                .background(look.accent)
                .glassGloss(22.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = "Play", tint = look.onAccent)
        }
    }
}

@Composable
fun LatestRow(entries: List<LatestEntry>, onClick: (LatestEntry) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        itemsIndexed(entries, key = { _, e -> e.item.messageId }) { _, entry ->
            LatestCard(entry, Modifier.fillParentMaxWidth(0.62f)) { onClick(entry) }
        }
    }
}

@Composable
private fun LatestCard(entry: LatestEntry, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalAppLook.current
    val overrides by ConfigRepository.overrides.collectAsState()
    val ov = overrides[entry.item.messageId]
    val custom = ov?.thumbnailFileId ?: 0
    val episodeTitle = ov?.title?.takeIf { it.isNotBlank() } ?: entry.item.caption
    val label = entry.badge?.label()

    Column(
        modifier = modifier
            .glassPressable(look.radius, TouchKind.Tile, onClick = onClick)
            .padding(8.dp)
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(112.dp)) {
            PosterImage(
                miniThumbnail = if (custom != 0) null else entry.item.miniThumbnail,
                fileId = if (custom != 0) custom else entry.item.thumbnailFileId,
                modifier = Modifier.fillMaxSize(),
                targetPx = 480,
                corner = LocalAppLook.current.scaled(12.dp)
            )
            if (label != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(LocalAppLook.current.scaled(8.dp)))
                        .background(Color(0xFFE53935))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Column(modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)) {
            Text(
                entry.group.title,
                color = look.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = nameLines(1),
                overflow = TextOverflow.Ellipsis
            )
            Text(
                episodeTitle.ifBlank { "Episode " + (entry.index + 1) },
                color = look.textSecondary,
                fontSize = 12.sp,
                maxLines = nameLines(1),
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun PosterRow(groups: List<SeriesGroup>, onClick: (SeriesGroup) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        itemsIndexed(groups, key = { _, g -> g.id }) { _, group ->
            PosterCard(group) { onClick(group) }
        }
    }
}

@Composable
private fun PosterCard(group: SeriesGroup, onClick: () -> Unit) {
    val look = LocalAppLook.current
    val cover = rememberCover(group)
    Column(modifier = Modifier.width(104.dp).pressableTile(onClick = onClick)) {
        PosterImage(
            miniThumbnail = cover.mini,
            fileId = cover.fileId,
            modifier = Modifier.size(width = 104.dp, height = 146.dp),
            targetPx = 400,
            corner = LocalAppLook.current.scaled(14.dp)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            group.title,
            color = look.text,
            fontSize = 12.sp,
            maxLines = nameLines(2),
            overflow = TextOverflow.Ellipsis
        )
    }
}
