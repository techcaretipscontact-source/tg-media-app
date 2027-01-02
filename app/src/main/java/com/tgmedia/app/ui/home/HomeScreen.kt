package com.tgmedia.app.ui.home

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.items
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import com.tgmedia.app.network.NetworkStatus
import android.widget.Toast
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.config.AdminChecker
import com.tgmedia.app.config.AdminHomeEditButton
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.series.GroupKind
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.ChannelState
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.components.GlassIconButton
import com.tgmedia.app.ui.components.TouchKind
import com.tgmedia.app.ui.components.glassPressable
import com.tgmedia.app.ui.components.LiquidBackdrop
import com.tgmedia.app.ui.components.liquidBackdropSource
import com.tgmedia.app.ui.components.liquidGlass
import com.tgmedia.app.ui.components.liquidGlassActive
import com.tgmedia.app.ui.components.rememberLiquidBackdrop
import com.tgmedia.app.ui.components.pressable
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.ui.theme.LocalAppLook
import com.tgmedia.app.ui.theme.ThemeMode

private val CATEGORIES = listOf("All", "Series", "Movies", "FanDub")

// How far the category row moves up on scroll. A small gap stays below Search and Refresh.
private val CATEGORY_LIFT = 16.dp

// Where the hero picture starts: just below Search and Refresh.
private val HERO_TOP = 64.dp

/**
 * Home. Everything on it is chosen by the admin:
 * the kind of each group, the Featured cards (and so the hero), the Latest episodes and the
 * S/E badges. Until the admin chooses, Featured shows the newest groups and Latest the newest episodes.
 */
@Composable
fun HomeScreen(
    onOpenSearch: () -> Unit,
    onOpenSeries: (String) -> Unit,
    onPlayGroup: (group: SeriesGroup, startMessageId: Long?) -> Unit,
    modifier: Modifier = Modifier,
    onEditFeatured: () -> Unit = {},
    onEditLatest: () -> Unit = {},
    // Status bar height: the hero picture goes behind it.
    topInset: Dp = 0.dp,
    // False while the full screen player is on top: Back belongs to the player then.
    backEnabled: Boolean = true
) {
    val look = LocalAppLook.current
    val liveState by ChannelRepository.state.collectAsState()
    val liveSeries by SeriesRepository.series.collectAsState()
    val liveHome by SeriesRepository.home.collectAsState()
    val liveBadges by SeriesRepository.badges.collectAsState()
    val liveLatest by HomeLoader.latest.collectAsState()
    val percent by HomeLoader.percent.collectAsState()
    val frozen by HomeLoader.frozen.collectAsState()
    val loaded by HomeLoader.loaded.collectAsState()
    val online by NetworkStatus.online.collectAsState()
    val overrides by ConfigRepository.overrides.collectAsState()
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    var category by rememberSaveable { mutableStateOf(0) }
    var activeIndex by rememberSaveable { mutableStateOf(0) }
    val context = LocalContext.current
    // Read from storage only when it is going to be shown.
    val needCache = !online || percent != null
    val cached = remember(needCache, online) { if (needCache) HomeCache.load(context) else null }

    // While a new load runs, the old Home stays exactly as it was.
    val state = frozen?.state ?: liveState
    val series = frozen?.series ?: liveSeries
    val home = frozen?.home ?: liveHome
    val badges = frozen?.badges ?: liveBadges
    val configuredLatest = if (frozen != null) frozen?.latest else liveLatest
    val ready = state as? ChannelState.Ready

    // Offline, or the first load is still running: titles only.
    val showCached = !online || (percent != null && frozen == null)

    fun toast(text: String) {
        Toast.makeText(context.applicationContext, text, Toast.LENGTH_SHORT).show()
    }

    val load: () -> Unit = {
        val old = if (loaded) HomeData(liveState, liveSeries, liveHome, liveBadges, liveLatest) else null
        HomeLoader.load(old) {
            Toast.makeText(context.applicationContext, "Could not refresh. Check your connection.", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(online) {
        if (!online || HomeLoader.percent.value != null) return@LaunchedEffect
        if (!HomeLoader.loaded.value) {
            load()
        } else {
            val current = ChannelRepository.state.value
            if (current !is ChannelState.Ready) {
                ChannelRepository.connect()
            } else if (current.query.isNotEmpty()) {
                ChannelRepository.search("")
            }
            // Not on every visit to this tab: only after the internet was lost.
            if (HomeLoader.takeWasOffline()) {
                ConfigRepository.refresh()
                SeriesRepository.refresh()
            }
        }
    }

    LaunchedEffect(liveHome.latest, liveState is ChannelState.Ready, percent == null) {
        if (online && percent == null && liveState is ChannelState.Ready) HomeLoader.fetchLatest()
    }

    val byId = remember(series) { series.associateBy { it.id } }
    val episodeMap = remember(series) {
        val map = HashMap<Long, Pair<SeriesGroup, Int>>()
        for (g in series) {
            for ((i, id) in g.episodeIds.withIndex()) {
                map[id] = Pair(g, i)
            }
        }
        map
    }

    val chosenFeatured = home.featured?.mapNotNull { byId[it] } ?: emptyList()
    val featuredAll = if (chosenFeatured.isNotEmpty()) chosenFeatured else series.take(3)
    val featured = featuredAll
    val heroGroup = featured.getOrNull(activeIndex) ?: featured.firstOrNull()

    val fallbackItems = if (home.latest == null && ready != null && ready.query.isEmpty()) {
        ready.items.filter { it.isVideo && episodeMap.containsKey(it.messageId) && !com.tgmedia.app.series.QualityStore.isCopy(it.messageId) }.take(12)
    } else {
        emptyList()
    }
    val latestItems = if (home.latest != null) (configuredLatest ?: emptyList()) else fallbackItems
    val latestEntries = latestItems.mapNotNull { item ->
        val pair = episodeMap[item.messageId]
        if (pair == null) null else LatestEntry(pair.first, item, pair.second, badges[item.messageId])
    }

    val newSeries = series.filter { it.kind == GroupKind.SERIES }
    val movies = series.filter { it.kind == GroupKind.MOVIE }
    val fandubs = series.filter { it.kind == GroupKind.FANDUB }
    // Series, Movies and FanDub are plain grids: no hero, Featured or Latest episodes.
    val gridGroups = when (category) {
        1 -> newSeries
        2 -> movies
        3 -> fandubs
        else -> null
    }

    // Remember titles and their places for the next time there is no internet.
    if (online && loaded && percent == null && ready != null && ready.query.isEmpty()) {
        fun card(g: SeriesGroup) = CachedCard(g.title, groupSubtitle(g), g.kind)
        val allLatest = latestItems.mapNotNull { item ->
            val pair = episodeMap[item.messageId] ?: return@mapNotNull null
            val name = overrides[item.messageId]?.title?.takeIf { it.isNotBlank() } ?: item.caption
            CachedCard(
                pair.first.title,
                name.ifBlank { "Episode " + (pair.second + 1) },
                pair.first.kind,
                badges[item.messageId]?.label() ?: ""
            )
        }
        val snapshot = CachedHome(
            featuredAll.map { card(it) },
            allLatest,
            newSeries.map { card(it) },
            movies.map { card(it) },
            fandubs.map { card(it) }
        )
        LaunchedEffect(snapshot) { HomeCache.save(context, snapshot) }
    }

    val openGroup: (SeriesGroup) -> Unit = { g ->
        if (g.kind == GroupKind.MOVIE && g.episodeIds.size == 1) {
            onPlayGroup(g, null)
        } else {
            onOpenSeries(g.id)
        }
    }
    val retry: () -> Unit = load
    val blocked: () -> Unit = { toast(if (online) "Loading, please wait" else "No Internet Connection") }

    // The list is recorded so the top bar glass can bend it.
    val topBackdrop = rememberLiquidBackdrop()

    val listState = rememberLazyListState()
    val heroPhotos by SeriesRepository.heroes.collectAsState()
    val overHero = !showCached && category == 0 && state is ChannelState.Ready && heroGroup != null
    val headerPx = with(LocalDensity.current) { (topInset + HOME_HEADER_HEIGHT).toPx() }
    // 0 while the picture is behind the header, 1 once the page has scrolled past it.
    val scrolled by remember(overHero, headerPx) {
        derivedStateOf {
            when {
                !overHero -> 1f
                listState.firstVisibleItemIndex > 0 -> 1f
                else -> {
                    // The hero is the first item, and its height follows its picture.
                    val hero = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0
                    (listState.firstVisibleItemScrollOffset / (hero - headerPx).coerceAtLeast(1f)).coerceIn(0f, 1f)
                }
            }
        }
    }

    // The category row follows the scroll up, and is back in its first place only at the very top.
    // It stays down while the "Loading..." label needs that space.
    val cachedListState = rememberLazyListState()
    val activeList = if (showCached) cachedListState else listState
    val maxLift by animateDpAsState(
        if (online && percent != null) 0.dp else CATEGORY_LIFT,
        label = "categoryLift"
    )
    val density = LocalDensity.current
    fun liftPx(): Int {
        val max = with(density) { maxLift.roundToPx() }
        return if (activeList.firstVisibleItemIndex > 0) max else activeList.firstVisibleItemScrollOffset.coerceAtMost(max)
    }

    // In Series, Movies and FanDub the chosen name is a big title while the page is at the very top.
    val atTop by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 8 }
    }

    fun selectCategory(index: Int) {
        category = index
        activeIndex = 0
        listState.requestScrollToItem(0)
    }

    BackHandler(enabled = backEnabled && !showCached && category != 0) { selectCategory(0) }

    Box(modifier = modifier.fillMaxSize()) {
        if (showCached) {
            CachedHomeList(cached, blocked, Modifier.liquidBackdropSource(topBackdrop), topInset, cachedListState)
        } else when (val st = state) {
            is ChannelState.Idle, is ChannelState.Loading -> CenterBox {
                CircularProgressIndicator()
            }
            is ChannelState.NotFound -> CenterBox {
                MessageWithRetry("Channel not found. The channel name in this build may be wrong.", retry)
            }
            is ChannelState.NotMember -> CenterBox {
                MessageWithRetry("You must be a member of the channel to view its media. Join the channel first, then tap Retry.", retry)
            }
            is ChannelState.Failed -> CenterBox {
                MessageWithRetry(st.message, retry)
            }
            is ChannelState.Ready -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().liquidBackdropSource(topBackdrop).rubberBand(),
                    contentPadding = PaddingValues(bottom = 110.dp)
                ) {
                    if (gridGroups == null) {
                        item(key = "hero") {
                            if (heroGroup != null) {
                                Column {
                                    Spacer(Modifier.height(topInset + HERO_TOP))
                                    // The admin's own photos are used on All only.
                                    HeroSection(group = heroGroup, photos = if (category == 0) heroPhotos else emptyMap())
                                }
                            } else {
                                Spacer(Modifier.height(topInset + HOME_HEADER_HEIGHT))
                            }
                        }
                        if (featured.isNotEmpty() || isAdmin) {
                            item(key = "featured") {
                                // Sits on the lower part of the hero picture.
                                Column(if (heroGroup != null) Modifier.pullUp(36.dp) else Modifier) {
                                    if (isAdmin) {
                                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                            AdminHomeEditButton("Edit featured", onEditFeatured)
                                        }
                                    }
                                    if (featured.isNotEmpty()) {
                                        FeaturedStrip(
                                            items = featured,
                                            resetKey = category,
                                            onActiveChange = { activeIndex = it },
                                            onOpen = openGroup,
                                            onPlay = { g -> onPlayGroup(g, null) }
                                        )
                                    }
                                }
                            }
                        }
                        if (latestEntries.isNotEmpty() || isAdmin) {
                            item(key = "latestTitle") {
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Box(modifier = Modifier.weight(1f)) { SectionTitle("Latest episodes") }
                                    AdminHomeEditButton("Edit", onEditLatest)
                                }
                            }
                            item(key = "latest") {
                                if (latestEntries.isNotEmpty()) {
                                    LatestRow(latestEntries) { entry -> onPlayGroup(entry.group, entry.item.messageId) }
                                } else {
                                    Text(
                                        "No episodes chosen yet. Tap Edit to choose.",
                                        color = look.textSecondary,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(horizontal = 20.dp)
                                    )
                                }
                            }
                        }
                        if (newSeries.isNotEmpty()) {
                            item(key = "seriesTitle") { SectionHeader("Series") { selectCategory(1) } }
                            item(key = "series") { PosterRow(newSeries, openGroup) }
                        }
                        if (movies.isNotEmpty()) {
                            item(key = "moviesTitle") { SectionHeader("Movies") { selectCategory(2) } }
                            item(key = "movies") { PosterRow(movies, openGroup) }
                        }
                        if (fandubs.isNotEmpty()) {
                            item(key = "fandubTitle") { SectionHeader("FanDub") { selectCategory(3) } }
                            item(key = "fandub") { PosterRow(fandubs, openGroup) }
                        }
                    } else {
                        // Leaves room for the big title under the category row.
                        item(key = "gridTop") { Spacer(Modifier.height(topInset + HOME_HEADER_HEIGHT + 36.dp)) }
                        items(gridGroups.chunked(3), key = { row -> "grid:" + row.first().id }) { row ->
                            PosterGridRow(row, openGroup)
                        }
                    }
                    if ((gridGroups ?: series).isEmpty()) {
                        item(key = "empty") {
                            Text(
                                "Nothing here yet.",
                                color = look.textSecondary,
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(32.dp)
                            )
                        }
                    }
                }
            }
        }

        // One band behind the whole header, only once the picture has scrolled away.
        if (overHero && scrolled > 0f) {
            Box(
                Modifier
                    .fillMaxWidth()
                    // The band gets shorter together with the category row.
                    .layout { measurable, constraints ->
                        val height = (topInset + HOME_HEADER_HEIGHT + 12.dp).roundToPx() - liftPx()
                        val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                        layout(placeable.width, height) { placeable.place(0, 0) }
                    }
                    .background(
                        Brush.verticalGradient(
                            0f to look.bg.copy(alpha = 0.94f * scrolled),
                            0.85f to look.bg.copy(alpha = 0.90f * scrolled),
                            1f to look.bg.copy(alpha = 0f)
                        )
                    )
            )
        }

        if (showCached || state is ChannelState.Ready) {
            CategoryRow(
                CATEGORIES,
                category,
                if (!showCached && category != 0 && atTop) category else -1,
                Modifier.align(Alignment.TopCenter)
                    .padding(top = topInset + CATEGORY_BAR_TOP)
                    .offset { IntOffset(0, -liftPx()) },
                color = look.text
            ) {
                // Without internet the saved page cannot be filtered.
                if (showCached) {
                    blocked()
                } else {
                    if (it != category) selectCategory(it)
                }
            }
        }

        HomeTopBar(
            refreshing = online && percent != null,
            onRefresh = { if (online) load() else blocked() },
            onOpenSearch = { if (showCached) blocked() else onOpenSearch() },
            backdrop = topBackdrop,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset)
        )

        // Below Search and Refresh, above All / Series / Movies / FanDub.
        val p = percent
        if (online && p != null) {
            Text(
                "Loading..." + p + "%",
                color = Color.White,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topInset + 56.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(LocalAppLook.current.scaled(10.dp)))
                    .padding(horizontal = 10.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun CenterBox(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun MessageWithRetry(message: String, onRetry: () -> Unit) {
    val look = LocalAppLook.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, color = look.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(
            "Retry",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 15.sp,
            modifier = Modifier.pressable(onClick = onRetry).padding(horizontal = 16.dp, vertical = 10.dp)
        )
    }
}

@Composable
private fun HomeTopBar(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenSearch: () -> Unit,
    backdrop: LiquidBackdrop,
    modifier: Modifier = Modifier
) {
    val look = LocalAppLook.current
    val liquid = liquidGlassActive()
    // White text sits on these, so every theme gets a tint that keeps it readable.
    val tint = if (look.settings.lite && !look.solid) Color.Transparent else when (look.settings.mode) {
        ThemeMode.Light -> Color.Black.copy(alpha = 0.42f)
        ThemeMode.Dark -> Color.Black.copy(alpha = 0.28f)
        ThemeMode.Amoled -> Color(0xFF26262B).copy(alpha = 0.55f)
    }
    val refreshIcon: @Composable () -> Unit = {
        if (refreshing) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
        } else {
            Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = Color.White)
        }
    }
    val searchLens = if (liquid) Modifier.liquidGlass(backdrop, look.radius, tint) else null
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (liquid) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .pressable(onClick = onRefresh)
                    .liquidGlass(backdrop, 24.dp, tint),
                contentAlignment = Alignment.Center
            ) { refreshIcon() }
        } else {
            GlassIconButton(
                onClick = onRefresh,
                modifier = Modifier.background(tint, CircleShape),
                size = 48.dp
            ) { refreshIcon() }
        }
        Spacer(Modifier.width(12.dp))
        Row(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .glassPressable(look.radius, TouchKind.TopBar, onClick = onOpenSearch, lens = searchLens)
                .then(
                    if (liquid) Modifier else Modifier.background(tint, RoundedCornerShape(look.radius))
                )
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = Color.White.copy(alpha = 0.85f))
            Spacer(Modifier.width(10.dp))
            Text("Search", color = Color.White.copy(alpha = 0.85f), fontSize = 15.sp)
        }
    }
}

/** Draws the item higher than its place, over the one before it. */
private fun Modifier.pullUp(by: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = by.roundToPx()
    layout(placeable.width, (placeable.height - shift).coerceAtLeast(0)) {
        placeable.place(0, -shift)
    }
}
