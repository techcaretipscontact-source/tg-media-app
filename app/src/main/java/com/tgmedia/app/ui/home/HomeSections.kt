package com.tgmedia.app.ui.home

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.heightIn
import com.tgmedia.app.ui.nameLines
import com.tgmedia.app.ui.components.glassGloss
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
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

// The hero takes the shape of its picture. Kept outside the list, so scrolling away and back
// does not make the page jump. Keyed by file id.
private val heroShapes = mutableStateMapOf<Int, Float>()
private var lastHeroShape: Float? = null

/** Big banner at the top. It cross-fades when the active featured card changes. */
@Composable
fun HeroSection(group: SeriesGroup?, photos: Map<String, Int> = emptyMap()) {
    val look = LocalAppLook.current

    val shownId = if (group != null) {
        val cover = rememberCover(group)
        photos[group.id]?.takeIf { it != 0 } ?: cover.fileId
    } else {
        0
    }
    // Until a new picture's shape is known, the last one is kept.
    val shape = heroShapes[shownId] ?: lastHeroShape
    SideEffect { if (shape != null) lastHeroShape = shape }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
    val target = when {
        group == null -> 0.dp
        shape != null -> maxWidth * shape
        else -> HERO_HEIGHT
    }
    val height by animateDpAsState(target, tween(350), label = "heroHeight")
    Box(modifier = Modifier.fillMaxWidth().height(height)) {
        if (group != null) {
            Crossfade(
                targetState = group,
                animationSpec = tween(550),
                label = "heroImage",
                modifier = Modifier.fillMaxSize()
            ) { g ->
                val cover = rememberCover(g)
                val own = photos[g.id] ?: 0
                val id = if (own != 0) own else cover.fileId
                PosterImage(
                    miniThumbnail = if (own != 0) null else cover.mini,
                    fileId = id,
                    modifier = Modifier.fillMaxSize(),
                    targetPx = 1280,
                    onShape = { if (id != 0) heroShapes[id] = it }
                )
            }
            // Soft shade from the top and from the bottom, in the theme's own colour.
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to look.bg.copy(alpha = 0.92f),
                        0.12f to look.bg.copy(alpha = 0.5f),
                        0.3f to look.bg.copy(alpha = 0f),
                        0.64f to look.bg.copy(alpha = 0f),
                        0.82f to look.bg.copy(alpha = 0.75f),
                        1f to look.bg
                    )
                )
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
                        .padding(start = 24.dp, end = 24.dp, bottom = 52.dp),
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        groupSubtitle(g),
                        color = look.text.copy(alpha = 0.85f),
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        g.title,
                        color = look.text,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = nameLines(2),
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
    }
}

/** Used only until the first picture has loaded. */
val HERO_HEIGHT = 300.dp

/** Where the category bar sits (just below Search) and how much room the list leaves above itself. */
val CATEGORY_BAR_TOP = 74.dp
val HOME_HEADER_HEIGHT = 122.dp

/**
 * Stays in place while the page scrolls under it. [color] is chosen by the page behind.
 * The name at [dropped] moves below the row, to the left, and grows into a title. -1 means none.
 */
@Composable
fun CategoryRow(
    names: List<String>,
    selected: Int,
    dropped: Int,
    modifier: Modifier = Modifier,
    color: Color,
    onSelect: (Int) -> Unit
) {
    // 0 = in the row, 1 = the big title below it.
    val drops = names.indices.map { index ->
        animateFloatAsState(if (index == dropped) 1f else 0f, tween(320), label = "categoryDrop")
    }
    Layout(
        modifier = modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        content = {
            names.forEachIndexed { index, name ->
                val isSelected = index == selected
                Text(
                    text = name,
                    color = color.copy(alpha = if (isSelected) 1f else 0.7f),
                    fontSize = 14.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier
                        .graphicsLayer {
                            val scale = 1f + 0.4f * drops[index].value
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        }
                        .pressable { onSelect(index) }
                        .padding(horizontal = 8.dp, vertical = 10.dp)
                )
            }
        }
    ) { measurables, constraints ->
        val items = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val width = constraints.maxWidth
        val rowHeight = items.maxOf { it.height }
        // The names still in the row share its width evenly.
        var used = 0f
        var count = 0f
        items.forEachIndexed { i, item ->
            val inRow = 1f - drops[i].value
            used += item.width * inRow
            count += inRow
        }
        val gap = (width - used) / (count + 1f)
        // Lines the title up with the left edge of the cards.
        val titleX = -12.dp.toPx()
        val height = rowHeight + (rowHeight * drops.maxOf { it.value }).roundToInt()
        layout(width, height) {
            var x = gap
            items.forEachIndexed { i, item ->
                val d = drops[i].value
                item.place((x + (titleX - x) * d).roundToInt(), (rowHeight * d).roundToInt())
                x += (item.width + gap) * (1f - d)
            }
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

/** A section title with "View All >" on its right. */
@Composable
fun SectionHeader(text: String, onViewAll: () -> Unit) {
    val look = LocalAppLook.current
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.weight(1f)) { SectionTitle(text) }
        Text(
            "View All >",
            color = look.textSecondary,
            fontSize = 14.sp,
            modifier = Modifier
                .padding(top = 12.dp)
                .pressable(onClick = onViewAll)
                .padding(horizontal = 20.dp, vertical = 10.dp)
        )
    }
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
    // Back to the first card when the category changes, not every time Home is opened.
    var lastKey by rememberSaveable { mutableStateOf(resetKey.toString()) }
    LaunchedEffect(resetKey) {
        if (lastKey != resetKey.toString()) {
            lastKey = resetKey.toString()
            listState.scrollToItem(0)
        }
    }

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
    Box(modifier = modifier) {
    Row(
        modifier = Modifier
            .padding(top = 12.dp)
            .fillMaxWidth()
            .glassPressable(look.radius, TouchKind.Tile, onClick = onOpen)
            // Keeps the text readable where the card lies over the picture.
            .background(look.bg.copy(alpha = 0.86f), RoundedCornerShape(look.radius))
            .padding(8.dp)
            .heightIn(min = 42.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(Modifier.width(54.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                group.title,
                color = look.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(groupSubtitle(group), color = look.textSecondary, fontSize = 12.sp, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(36.dp)
                .pressable(onClick = onPlay)
                .clip(CircleShape)
                .background(look.accent)
                .glassGloss(18.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = "Play", tint = look.onAccent)
        }
    }
    PosterImage(
        miniThumbnail = cover.mini,
        fileId = cover.fileId,
        modifier = Modifier.align(Alignment.BottomStart)
            .padding(start = 8.dp, bottom = 8.dp)
            .size(width = 44.dp, height = 62.dp),
        targetPx = 300,
        corner = LocalAppLook.current.scaled(10.dp)
    )
    }
}

@Composable
fun LatestRow(entries: List<LatestEntry>, onClick: (LatestEntry) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        itemsIndexed(entries, key = { _, e -> e.item.messageId }) { _, entry ->
            LatestCard(entry, Modifier.fillParentMaxWidth(0.50f)) { onClick(entry) }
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
        Box(modifier = Modifier.fillMaxWidth().height(90.dp)) {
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
                    Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 5.dp)) {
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

/** One line of the three column grid. */
@Composable
fun PosterGridRow(groups: List<SeriesGroup>, onClick: (SeriesGroup) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        groups.forEach { group ->
            PosterCard(group, Modifier.weight(1f)) { onClick(group) }
        }
        // Keeps the cards of a short last line the same width as the others.
        repeat(3 - groups.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun PosterCard(group: SeriesGroup, modifier: Modifier = Modifier.width(104.dp), onClick: () -> Unit) {
    val look = LocalAppLook.current
    val cover = rememberCover(group)
    Column(modifier = modifier.pressableTile(onClick = onClick)) {
        PosterImage(
            miniThumbnail = cover.mini,
            fileId = cover.fileId,
            modifier = Modifier.fillMaxWidth().aspectRatio(104f / 146f),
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
