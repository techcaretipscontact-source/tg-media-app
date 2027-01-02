package com.tgmedia.app

import com.tgmedia.app.ui.components.LocalBarSpace
import androidx.compose.runtime.CompositionLocalProvider
import com.tgmedia.app.ui.components.LocalLiquidBackdrop
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.SizeTransform
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.tgmedia.app.ui.player.FLOAT_HEIGHT
import com.tgmedia.app.ui.player.FLOAT_WIDTH
import kotlin.math.roundToInt
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.zIndex
import com.tgmedia.app.ui.player.MINI_HEIGHT
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tgmedia.app.config.AdminChecker
import com.tgmedia.app.config.AdminFeaturedEditor
import com.tgmedia.app.config.AdminLatestEditor
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.downloads.DownloadManager
import com.tgmedia.app.network.NetworkStatus
import com.tgmedia.app.ui.home.HomeCache
import com.tgmedia.app.ui.home.HomeLoader
import com.tgmedia.app.downloads.EnqueueResult
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.AuthState
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.telegram.TelegramAuth
import com.tgmedia.app.ui.auth.AuthScreen
import com.tgmedia.app.ui.channel.ChannelScreen
import com.tgmedia.app.ui.components.MainTab
import com.tgmedia.app.ui.components.TabBar
import com.tgmedia.app.ui.components.ambientGlow
import com.tgmedia.app.ui.components.liquidBackdropSource
import com.tgmedia.app.ui.components.rememberLiquidBackdrop
import com.tgmedia.app.ui.downloads.DownloadedGroupScreen
import com.tgmedia.app.ui.downloads.DownloadsScreen
import com.tgmedia.app.ui.home.HomeScreen
import com.tgmedia.app.ui.me.AppearanceScreen
import com.tgmedia.app.ui.me.MeScreen
import com.tgmedia.app.ui.player.PlayerScreen
import com.tgmedia.app.ui.player.StreamingPlayerScreen
import com.tgmedia.app.ui.search.SearchScreen
import com.tgmedia.app.ui.settings.SettingsScreen
import com.tgmedia.app.ui.theme.LocalAppLook
import com.tgmedia.app.ui.watch.WatchScreen
import com.tgmedia.app.ui.theme.TGMediaTheme
import com.tgmedia.app.ui.theme.ThemeStore

sealed class Screen {
    data object Home : Screen()
    data class Stream(val startFileId: Int, val backTo: Screen = Screen.Home) : Screen()
    data class SaveOffline(
        val fileId: Int,
        val sizeBytes: Long,
        val title: String,
        val backTo: Screen = Screen.Home
    ) : Screen()
    data object Settings : Screen()
    // Replaces the old Screen.Series + Screen.StreamEpisodes: hosts the player and, when groupId
    // is non-null, the season dropdown/chips/suggestions/admin menu below it (see WatchScreen).
    data class Watch(
        val groupId: String?,
        val startMessageId: Long? = null,
        val backTo: Screen,
        // true when opened from Downloads: offlineItems are the already-downloaded episodes (no
        // fetch is done), and suggestions + the Download button are hidden.
        val offline: Boolean = false,
        val offlineItems: List<MediaItem>? = null,
        val offlineTitle: String? = null
    ) : Screen()
    data object Downloads : Screen()
    data object Me : Screen()
    data object Appearance : Screen()
    data object Search : Screen()
    data object AdminVideos : Screen()
    data class DownloadedGroup(val key: String) : Screen()
    data object EditFeatured : Screen()
    data object EditLatest : Screen()
}

/** These open in the player layer above the pages, not as a page. */
private fun Screen.isPlayer(): Boolean =
    this is Screen.Stream || this is Screen.SaveOffline || this is Screen.Watch

/** The tab bar hides on Search and inside a downloaded group (and under the full player). */
private fun Screen.barHidden(): Boolean = this is Screen.Search || this is Screen.DownloadedGroup

private fun Screen.tab(): MainTab = when (this) {
    is Screen.Downloads -> MainTab.Download
    is Screen.DownloadedGroup -> MainTab.Download
    is Screen.Me -> MainTab.Me
    is Screen.Appearance -> MainTab.Me
    is Screen.AdminVideos -> MainTab.Me
    is Screen.Settings -> MainTab.Me
    else -> MainTab.Home
}

private fun Screen.backTarget(): Screen? = when (this) {
    is Screen.Home -> null
    is Screen.Stream -> this.backTo
    is Screen.SaveOffline -> this.backTo
    is Screen.Watch -> this.backTo
    is Screen.Settings -> Screen.Me
    is Screen.Downloads -> Screen.Home
    is Screen.Me -> Screen.Home
    is Screen.Appearance -> Screen.Me
    is Screen.Search -> Screen.Home
    is Screen.AdminVideos -> Screen.Me
    is Screen.DownloadedGroup -> Screen.Downloads
    is Screen.EditFeatured -> Screen.Home
    is Screen.EditLatest -> Screen.Home
}

/** Room kept at the bottom so content is not hidden behind the floating tab bar. Home does it itself. */
private fun Screen.bottomSpace(): Dp = when (this) {
    is Screen.Home -> 0.dp
    is Screen.Stream -> 0.dp
    is Screen.SaveOffline -> 0.dp
    is Screen.Watch -> 0.dp
    is Screen.Search -> 0.dp
    is Screen.DownloadedGroup -> 0.dp
    else -> 76.dp
}

private val PLAYER_EASE = CubicBezierEasing(0.22f, 0.9f, 0.3f, 1f)

class MainActivity : ComponentActivity() {
    // Phase 4: on Android 13+ a foreground service's notification stays invisible until this
    // permission is granted - the service still runs either way, so this is only ever cosmetic.
    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        com.tgmedia.app.ui.components.TelegramImageLoader.trimMemory(level)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(applicationContext)
        enableEdgeToEdge()
        ThemeStore.init(applicationContext)
        com.tgmedia.app.series.QualityStore.init(applicationContext)
        com.tgmedia.app.update.UpdateManager.init(applicationContext)
        DownloadManager.init(applicationContext)
        NetworkStatus.init(applicationContext)
        TelegramAuth.start(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            TGMediaTheme {
                CrashReportDialog()
                val look = LocalAppLook.current
                val auth by TelegramAuth.state.collectAsState()
                val updateStatus by com.tgmedia.app.update.UpdateManager.status.collectAsState()
                LaunchedEffect(auth) {
                    if (auth is AuthState.Ready) com.tgmedia.app.update.UpdateManager.check()
                }
                val blockedInfo = (updateStatus as? com.tgmedia.app.update.UpdateManager.Status.Blocked)?.info
                // Login screens stay reachable: without a login the update cannot be downloaded.
                val loggingIn = auth is AuthState.WaitPhone || auth is AuthState.WaitCode || auth is AuthState.WaitPassword
                if (updateStatus is com.tgmedia.app.update.UpdateManager.Status.Tampered) {
                    com.tgmedia.app.update.TamperedScreen()
                } else if (blockedInfo != null && !loggingIn) {
                    com.tgmedia.app.update.UpdateBlockedScreen(blockedInfo)
                } else {
                Scaffold(modifier = Modifier.fillMaxSize(), containerColor = look.bg) { padding ->
                    val availableInfo = (updateStatus as? com.tgmedia.app.update.UpdateManager.Status.Available)?.info
                    // Opened without internet: go straight to Downloads.
                    var screen by remember {
                        mutableStateOf<Screen>(if (NetworkStatus.online.value) Screen.Home else Screen.Downloads)
                    }
                    var lastTab by remember { mutableStateOf(MainTab.Home) }
                    // The player lives beside the pages: minimizing only changes its layout.
                    var player by remember { mutableStateOf<Screen?>(null) }
                    var mini by remember { mutableStateOf(false) }
                    var closing by remember { mutableStateOf(false) }
                    // Floating screen (mini is also true while it is on).
                    var floating by remember { mutableStateOf(false) }
                    var floatPos by remember { mutableStateOf(Offset.Zero) }
                    var areaOrigin by remember { mutableStateOf(Offset.Zero) }
                    var areaSize by remember { mutableStateOf(IntSize.Zero) }

                    LaunchedEffect(auth) {
                        if (auth !is AuthState.Ready) {
                            screen = if (NetworkStatus.online.value) Screen.Home else Screen.Downloads
                            if (auth is AuthState.LoggingOut) {
                                HomeLoader.reset()
                                HomeCache.clear(applicationContext)
                            }
                            player = null
                            mini = false
                            floating = false
                        } else {
                            AdminChecker.check()
                            ConfigRepository.refresh()
                            SeriesRepository.refresh()
                            DownloadManager.refreshAll()
                        }
                    }

                    if (auth is AuthState.Ready) {
                        val currentTab = if (screen.barHidden()) lastTab else screen.tab()
                        SideEffect { lastTab = currentTab }

                        BackHandler(enabled = screen.backTarget() != null) {
                            val target = screen.backTarget()
                            if (target != null) {
                                screen = target
                            }
                        }

                        val context = LocalContext.current
                        val focusManager = LocalFocusManager.current
                        val closePlayer: () -> Unit = {
                            player = null
                            mini = false
                            floating = false
                            closing = false
                        }
                        val openPlayer: (Screen) -> Unit = { target ->
                            focusManager.clearFocus()
                            val running = player
                            // Opening the group that is already playing just expands it.
                            val same = running is Screen.Watch && target is Screen.Watch &&
                                running.groupId == target.groupId && running.offline == target.offline &&
                                target.startMessageId == null
                            if (!same) player = target
                            mini = false
                            floating = false
                            closing = false
                        }
                        val playerBack: () -> Unit = {
                            val previous = when (val p = player) {
                                is Screen.Watch -> p.backTo
                                is Screen.Stream -> p.backTo
                                else -> null
                            }
                            // Closing from the full player slides it down first.
                            if (previous != null && previous.isPlayer()) player = previous else closing = true
                        }
                        val fullPlayer = player != null && !mini
                        // Home draws behind the status bar; every other page starts below it.
                        val topInset = padding.calculateTopPadding()
                        val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
                        val miniSpace = if (mini && !floating) MINI_HEIGHT + 8.dp else 0.dp

                        // The floating screen moves between the top buttons and the tab bar.
                        val density = LocalDensity.current
                        val floatW = with(density) { FLOAT_WIDTH.toPx() }
                        val floatH = with(density) { FLOAT_HEIGHT.toPx() }
                        val edge = with(density) { 4.dp.toPx() }
                        val topLimit = with(density) { (topInset + 64.dp).toPx() }
                        val tabHeight = with(density) { 64.dp.toPx() }
                        fun inside(p: Offset, lowest: Float): Offset = Offset(
                            p.x.coerceIn(edge, (areaSize.width - floatW - edge).coerceAtLeast(edge)),
                            p.y.coerceIn(topLimit, lowest.coerceAtLeast(topLimit))
                        )
                        val restLowest = areaSize.height - tabHeight - floatH
                        // Opens where the finger is.
                        val float: (Offset) -> Unit = { finger ->
                            floatPos = inside(finger - areaOrigin - Offset(floatW / 2f, floatH / 2f), restLowest)
                            mini = true
                            floating = true
                        }
                        val floatDrag: (Offset) -> Unit = { amount ->
                            // While dragging it may go down over the tab bar.
                            floatPos = inside(floatPos + amount, areaSize.height - floatH / 3f)
                        }
                        val floatDragEnd: () -> Unit = {
                            // Its middle is on the tab bar or below: close the video completely.
                            if (floatPos.y + floatH / 2f > areaSize.height - tabHeight) {
                                closePlayer()
                            } else {
                                floatPos = inside(floatPos, restLowest)
                            }
                        }
                        // After a rotation it must still be on the screen.
                        LaunchedEffect(areaSize) {
                            if (floating) floatPos = inside(floatPos, restLowest)
                        }
                        val saveOffline: (Int, Long, String) -> Unit = { fileId, sizeBytes, title ->
                            val result = DownloadManager.enqueue(fileId, sizeBytes, title)
                            val message = when (result) {
                                EnqueueResult.Added -> "Added to Downloads"
                                EnqueueResult.AlreadyQueued -> "Already downloading"
                                EnqueueResult.AlreadyDownloaded -> "Already downloaded"
                                EnqueueResult.Unavailable -> "This video cannot be saved"
                                EnqueueResult.NotEnoughSpace -> "Not enough storage space"
                            }
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }

                        // The pages are recorded here so the tab bar glass can bend them.
                        val backdrop = rememberLiquidBackdrop()
                        val liquidActive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            !look.solid && look.settings.liquid && !look.settings.lite
                        // Lite mode has no band behind the tab bar.
                        val noBand = liquidActive || (!look.solid && look.settings.lite)

                        Box(
                            modifier = Modifier.fillMaxSize().padding(
                                start = padding.calculateStartPadding(direction),
                                end = padding.calculateEndPadding(direction),
                                bottom = padding.calculateBottomPadding()
                            ).onGloballyPositioned {
                                areaOrigin = it.positionInWindow()
                                areaSize = it.size
                            }
                        ) {
                            // Keeps each tab's scroll place while another tab is open.
                            val tabStates = rememberSaveableStateHolder()
                            AnimatedContent(
                                targetState = screen,
                                modifier = Modifier.fillMaxSize().liquidBackdropSource(backdrop).ambientGlow(look),
                                transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(160)) },
                                label = "screen"
                            ) { s ->
                                // These scroll under the tab bar, so its glass has something to bend.
                                val underBar = s is Screen.Downloads || s is Screen.Me || s is Screen.Appearance
                                val endSpace = s.bottomSpace() + miniSpace +
                                    (if (mini && !floating && s.barHidden()) 8.dp else 0.dp)
                                val bottom = Modifier.padding(
                                    top = if (s is Screen.Home) 0.dp else topInset,
                                    bottom = if (underBar) 0.dp else endSpace
                                )
                                val page: @Composable () -> Unit = {
                                when (s) {
                                    is Screen.Home -> HomeScreen(
                                        onOpenSearch = { screen = Screen.Search },
                                        onOpenSeries = { id -> openPlayer(Screen.Watch(groupId = id, backTo = Screen.Home)) },
                                        onPlayGroup = { group, startId ->
                                            openPlayer(Screen.Watch(groupId = group.id, startMessageId = startId, backTo = Screen.Home))
                                        },
                                        onEditFeatured = { screen = Screen.EditFeatured },
                                        onEditLatest = { screen = Screen.EditLatest },
                                        topInset = topInset,
                                        backEnabled = !fullPlayer,
                                        modifier = bottom
                                    )
                                    is Screen.Search -> SearchScreen(
                                        onBack = { screen = Screen.Home },
                                        onOpenSeries = { id -> openPlayer(Screen.Watch(groupId = id, backTo = Screen.Search)) },
                                        backEnabled = !fullPlayer,
                                        modifier = bottom
                                    )
                                    // Handled by the player layer below.
                                    is Screen.Stream, is Screen.SaveOffline, is Screen.Watch -> Unit
                                    is Screen.Settings -> SettingsScreen(
                                        onBack = { screen = Screen.Me },
                                        modifier = bottom
                                    )
                                    is Screen.Downloads -> DownloadsScreen(
                                        onOpenGroup = { key -> screen = Screen.DownloadedGroup(key) },
                                        onBrowse = { screen = Screen.Home },
                                        modifier = bottom
                                    )
                                    is Screen.DownloadedGroup -> DownloadedGroupScreen(
                                        groupKey = s.key,
                                        onBack = { screen = Screen.Downloads },
                                        onPlay = { items, startIndex, title ->
                                            // groupKeyFor() prefixes a live group's key with "g_"; a single ungrouped
                                            // downloaded video gets "v_<fileId>" instead - no live group to look up.
                                            val gid = if (s.key.startsWith("g_")) s.key.removePrefix("g_") else null
                                            openPlayer(Screen.Watch(
                                                groupId = gid,
                                                startMessageId = items.getOrNull(startIndex)?.messageId,
                                                backTo = Screen.DownloadedGroup(s.key),
                                                offline = true,
                                                offlineItems = items,
                                                offlineTitle = title
                                            ))
                                        },
                                        modifier = bottom
                                    )
                                    is Screen.Me -> MeScreen(
                                        onOpenAppearance = { screen = Screen.Appearance },
                                        modifier = bottom,
                                        onOpenAdminVideos = { screen = Screen.AdminVideos },
                                        onOpenFinder = { screen = Screen.Settings }
                                    )
                                    is Screen.Appearance -> AppearanceScreen(
                                        onBack = { screen = Screen.Me },
                                        modifier = bottom
                                    )
                                    is Screen.EditFeatured -> AdminFeaturedEditor(
                                        onBack = { screen = Screen.Home },
                                        modifier = bottom
                                    )
                                    is Screen.EditLatest -> AdminLatestEditor(
                                        onBack = { screen = Screen.Home },
                                        modifier = bottom
                                    )
                                    is Screen.AdminVideos -> ChannelScreen(
                                        modifier = bottom,
                                        onPlayVideo = { fileId -> openPlayer(Screen.Stream(fileId, Screen.AdminVideos)) },
                                        onSaveOffline = saveOffline,
                                        onOpenSettings = { screen = Screen.Settings },
                                        onOpenSeries = { id -> openPlayer(Screen.Watch(groupId = id, backTo = Screen.AdminVideos)) }
                                    )
                                }
                                }
                                CompositionLocalProvider(LocalBarSpace provides if (underBar) endSpace else 0.dp) {
                                    if (s is Screen.Home || s is Screen.Downloads || s is Screen.Me) {
                                        tabStates.SaveableStateProvider(s.tab().name) { page() }
                                    } else {
                                        page()
                                    }
                                }
                            }

                            // While a finger slides on the tab bar, the page fades behind that tab's icon.
                            var scrub by remember { mutableStateOf<MainTab?>(null) }
                            var shownScrub by remember { mutableStateOf(MainTab.Home) }
                            SideEffect { scrub?.let { shownScrub = it } }
                            AnimatedVisibility(
                                visible = scrub != null,
                                enter = fadeIn(tween(220)),
                                exit = fadeOut(tween(220))
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize().background(look.bg.copy(alpha = 0.94f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    // The icons travel the way the finger does: the old one leaves
                                    // toward it and the new one comes from the other side.
                                    AnimatedContent(
                                        targetState = scrub ?: shownScrub,
                                        transitionSpec = {
                                            val way = if (targetState.ordinal > initialState.ordinal) 1 else -1
                                            (slideInHorizontally(tween(260)) { -way * it / 2 } + fadeIn(tween(260)) togetherWith
                                                slideOutHorizontally(tween(260)) { way * it / 2 } + fadeOut(tween(200)))
                                                .using(SizeTransform(clip = false))
                                        },
                                        label = "scrubIcon"
                                    ) { tab ->
                                        Icon(
                                            tab.icon,
                                            contentDescription = null,
                                            tint = look.text.copy(alpha = 0.18f),
                                            modifier = Modifier.size(160.dp)
                                        )
                                    }
                                }
                            }

                            // Player layer. It stays composed while minimized, so the same ExoPlayer keeps running.
                            BackHandler(enabled = fullPlayer) { playerBack() }
                            val active = player
                            if (active != null) {
                                val barShown = !screen.barHidden()
                                key(active) {
                                    val enter = remember { Animatable(1f) }
                                    LaunchedEffect(mini) {
                                        if (!mini) enter.animateTo(0f, tween(400, easing = PLAYER_EASE))
                                        else enter.snapTo(0f)
                                    }
                                    LaunchedEffect(closing) {
                                        if (closing) {
                                            enter.animateTo(1f, tween(400, easing = PLAYER_EASE))
                                            closePlayer()
                                        }
                                    }
                                    val miniRise = remember { Animatable(0f) }
                                    LaunchedEffect(mini) {
                                        if (mini) {
                                            enter.snapTo(0f)
                                            miniRise.snapTo(1f)
                                            miniRise.animateTo(0f, tween(300, easing = PLAYER_EASE))
                                        }
                                    }
                                    val place = if (floating) {
                                        Modifier
                                            .align(AbsoluteAlignment.TopLeft)
                                            .absoluteOffset { IntOffset(floatPos.x.roundToInt(), floatPos.y.roundToInt()) }
                                    } else if (mini) {
                                        Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(start = 8.dp, end = 8.dp, bottom = if (barShown) 64.dp else 8.dp)
                                            .graphicsLayer { translationY = -miniRise.value * 120.dp.toPx() }
                                    } else {
                                        Modifier
                                            .fillMaxSize()
                                            .graphicsLayer { translationY = enter.value * size.height }
                                            // Blocks touches from reaching the page underneath.
                                            .pointerInput(Unit) {}
                                            .background(look.bg)
                                            .padding(top = topInset)
                                    }
                                    CompositionLocalProvider(LocalLiquidBackdrop provides backdrop) {
                                    Box(modifier = place.zIndex(2f)) {
                                        when (active) {
                                            is Screen.Watch -> WatchScreen(
                                                groupId = active.groupId,
                                                startMessageId = active.startMessageId,
                                                offline = active.offline,
                                                offlineItems = active.offlineItems,
                                                offlineTitle = active.offlineTitle,
                                                onBack = playerBack,
                                                onOpenGroup = { id -> openPlayer(Screen.Watch(groupId = id, backTo = active)) },
                                                onOpenDownloads = {
                                                    mini = true
                                                    screen = Screen.Downloads
                                                },
                                                minimized = mini,
                                                onMinimize = { mini = true },
                                                onExpand = { mini = false; floating = false },
                                                onClose = closePlayer,
                                                floating = floating,
                                                onFloat = float,
                                                onFloatDrag = floatDrag,
                                                onFloatDragEnd = floatDragEnd
                                            )
                                            is Screen.Stream -> {
                                                // Snapshot: searching or refreshing must not change what is playing.
                                                val items = remember { ChannelRepository.videoItems() }
                                                val startIndex = items.indexOfFirst { it.videoFileId == active.startFileId }.coerceAtLeast(0)
                                                StreamingPlayerScreen(
                                                    items = items,
                                                    startIndex = startIndex,
                                                    onBack = playerBack,
                                                    minimized = mini,
                                                    onMinimize = { mini = true },
                                                    onExpand = { mini = false; floating = false },
                                                    onClose = closePlayer,
                                                    floating = floating,
                                                    onFloat = float,
                                                    onFloatDrag = floatDrag,
                                                    onFloatDragEnd = floatDragEnd
                                                )
                                            }
                                            is Screen.SaveOffline -> PlayerScreen(
                                                fileId = active.fileId,
                                                totalSizeHint = active.sizeBytes,
                                                title = active.title,
                                                onBack = closePlayer
                                            )
                                            else -> Unit
                                        }
                                    }
                                    }
                                }
                            }
                            AnimatedVisibility(
                                visible = !screen.barHidden() && !fullPlayer,
                                modifier = Modifier.align(Alignment.BottomCenter),
                                enter = slideInVertically(animationSpec = tween(600, easing = PLAYER_EASE)) { it },
                                exit = slideOutVertically(animationSpec = tween(600, easing = PLAYER_EASE)) { it }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            Brush.verticalGradient(
                                                0f to look.bg.copy(alpha = 0f),
                                                0.45f to look.bg.copy(alpha = if (noBand) 0f else 0.25f),
                                                1f to look.bg.copy(alpha = if (noBand) 0f else 0.55f)
                                            )
                                        )
                                        .padding(top = 30.dp)
                                ) {
                                    TabBar(
                                        selected = currentTab,
                                        onSelect = { tab ->
                                            val target: Screen = when (tab) {
                                                MainTab.Home -> Screen.Home
                                                MainTab.Download -> Screen.Downloads
                                                MainTab.Me -> Screen.Me
                                            }
                                            if (screen != target) {
                                                screen = target
                                            }
                                        },
                                        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
                                        backdrop = backdrop,
                                        onScrub = { scrub = it }
                                    )
                                }
                            }
                        }
                    } else {
                        AuthScreen(Modifier.padding(padding))
                    }
                    availableInfo?.let {
                        com.tgmedia.app.update.UpdateAvailableBanner(it)
                    }
                }
            }
        }
        }
    }
}
