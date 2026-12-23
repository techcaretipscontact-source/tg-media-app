package com.tgmedia.app.ui.home

import android.widget.Toast
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.size
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
    onEditLatest: () -> Unit = {}
) {
    val look = LocalAppLook.current
    val state by ChannelRepository.state.collectAsState()
    val series by SeriesRepository.series.collectAsState()
    val home by SeriesRepository.home.collectAsState()
    val badges by SeriesRepository.badges.collectAsState()
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    var category by remember { mutableStateOf(0) }
    var activeIndex by remember { mutableStateOf(0) }
    var configuredLatest by remember { mutableStateOf<List<MediaItem>?>(null) }

    LaunchedEffect(Unit) {
        val current = ChannelRepository.state.value
        if (current !is ChannelState.Ready) {
            ChannelRepository.connect()
        } else if (current.query.isNotEmpty()) {
            ChannelRepository.search("")
        }
        ConfigRepository.refresh()
        SeriesRepository.refresh()
    }

    val ready = state as? ChannelState.Ready

    var refreshing by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableStateOf(0) }
    val refreshScope = rememberCoroutineScope()
    val context = LocalContext.current
    val refresh: () -> Unit = {
        if (!refreshing) {
            refreshing = true
            refreshScope.launch {
                val channel = CompletableDeferred<Boolean>()
                val config = CompletableDeferred<Boolean>()
                val groups = CompletableDeferred<Boolean>()
                if (ChannelRepository.state.value is ChannelState.Ready) {
                    ChannelRepository.refresh { channel.complete(it) }
                } else {
                    ChannelRepository.connect()
                }
                ConfigRepository.refresh { config.complete(it) }
                SeriesRepository.refresh { groups.complete(it) }
                val ok = withTimeoutOrNull(20_000L) {
                    val state = ChannelRepository.state.first { it !is ChannelState.Loading }
                    if (!channel.isCompleted) channel.complete(state is ChannelState.Ready)
                    listOf(channel.await(), config.await(), groups.await()).all { it }
                } ?: false
                refreshTick++
                refreshing = false
                if (!ok) Toast.makeText(context, "Could not refresh. Check your connection.", Toast.LENGTH_SHORT).show()
            }
        }
    }
    LaunchedEffect(home.latest, ready != null, refreshTick) {
        val ids = home.latest
        if (ids == null) {
            configuredLatest = null
        } else if (ready != null) {
            ChannelRepository.fetchByIds(ids) { list -> configuredLatest = list }
        }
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

    fun matches(g: SeriesGroup): Boolean = when (category) {
        1 -> g.kind == GroupKind.SERIES
        2 -> g.kind == GroupKind.MOVIE
        3 -> g.kind == GroupKind.FANDUB
        else -> true
    }

    val chosenFeatured = home.featured?.mapNotNull { byId[it] } ?: emptyList()
    val featuredAll = if (chosenFeatured.isNotEmpty()) chosenFeatured else series.take(3)
    val featured = featuredAll.filter { matches(it) }
    val heroGroup = featured.getOrNull(activeIndex) ?: featured.firstOrNull()

    val fallbackItems = if (home.latest == null && ready != null && ready.query.isEmpty()) {
        ready.items.filter { it.isVideo && episodeMap.containsKey(it.messageId) }.take(12)
    } else {
        emptyList()
    }
    val latestItems = if (home.latest != null) (configuredLatest ?: emptyList()) else fallbackItems
    val latestEntries = latestItems.mapNotNull { item ->
        val pair = episodeMap[item.messageId]
        if (pair == null) null else LatestEntry(pair.first, item, pair.second, badges[item.messageId])
    }.filter { matches(it.group) }

    val newSeries = series.filter { it.kind == GroupKind.SERIES }
    val movies = series.filter { it.kind == GroupKind.MOVIE }
    val fandubs = series.filter { it.kind == GroupKind.FANDUB }
    val showLatest = category != 2
    val showNewSeries = category == 0 || category == 1
    val showMovies = category == 0 || category == 2
    val showFandub = category == 0 || category == 3

    val openGroup: (SeriesGroup) -> Unit = { g ->
        if (g.kind == GroupKind.MOVIE && g.episodeIds.size == 1) {
            onPlayGroup(g, null)
        } else {
            onOpenSeries(g.id)
        }
    }
    val retry: () -> Unit = {
        ChannelRepository.connect()
        ConfigRepository.refresh()
        SeriesRepository.refresh()
    }

    // The list is recorded so the top bar glass can bend it.
    val topBackdrop = rememberLiquidBackdrop()

    Box(modifier = modifier.fillMaxSize()) {
        when (val st = state) {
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
                    modifier = Modifier.fillMaxSize().liquidBackdropSource(topBackdrop).rubberBand(),
                    contentPadding = PaddingValues(bottom = 110.dp)
                ) {
                    item(key = "hero") {
                        HeroSection(group = heroGroup) { color ->
                            CategoryRow(CATEGORIES, category, color) {
                                category = it
                                activeIndex = 0
                            }
                        }
                    }
                    if (featured.isNotEmpty() || isAdmin) {
                        item(key = "featured") {
                            Column {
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
                    if (showLatest && (latestEntries.isNotEmpty() || isAdmin)) {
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
                    if (showNewSeries && newSeries.isNotEmpty()) {
                        item(key = "seriesTitle") { SectionTitle("New series") }
                        item(key = "series") { PosterRow(newSeries, openGroup) }
                    }
                    if (showMovies && movies.isNotEmpty()) {
                        item(key = "moviesTitle") { SectionTitle("Movies") }
                        item(key = "movies") { PosterRow(movies, openGroup) }
                    }
                    if (showFandub && fandubs.isNotEmpty()) {
                        item(key = "fandubTitle") { SectionTitle("FanDub") }
                        item(key = "fandub") { PosterRow(fandubs, openGroup) }
                    }
                    if (series.isEmpty()) {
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

        HomeTopBar(
            refreshing = refreshing,
            onRefresh = refresh,
            onOpenSearch = onOpenSearch,
            backdrop = topBackdrop,
            modifier = Modifier.align(Alignment.TopCenter)
        )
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
    val tint = when (look.settings.mode) {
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
