package com.tgmedia.app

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
import com.tgmedia.app.downloads.EnqueueResult
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.AuthState
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.telegram.TelegramAuth
import com.tgmedia.app.ui.auth.AuthScreen
import com.tgmedia.app.ui.channel.ChannelScreen
import com.tgmedia.app.ui.components.MainTab
import com.tgmedia.app.ui.components.TabBar
import com.tgmedia.app.ui.downloads.DownloadedGroupScreen
import com.tgmedia.app.ui.downloads.DownloadsScreen
import com.tgmedia.app.ui.home.HomeScreen
import com.tgmedia.app.ui.me.AppearanceScreen
import com.tgmedia.app.ui.me.MeScreen
import com.tgmedia.app.ui.player.PlayerScreen
import com.tgmedia.app.ui.player.StreamingPlayerScreen
import com.tgmedia.app.ui.search.SearchScreen
import com.tgmedia.app.ui.series.SeriesScreen
import com.tgmedia.app.ui.settings.SettingsScreen
import com.tgmedia.app.ui.theme.LocalAppLook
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
    data class Series(val id: String) : Screen()
    data class StreamEpisodes(
        val seriesId: String,
        val items: List<MediaItem>,
        val startIndex: Int,
        val backTo: Screen,
        // The group's own title (shown above the episode chips) and whether these items came
        // from Downloads (offline - hides the suggestions grid).
        val groupTitle: String? = null,
        val offline: Boolean = false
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

private fun Screen.isPlayer(): Boolean =
    this is Screen.Stream || this is Screen.SaveOffline || this is Screen.StreamEpisodes

/** The tab bar hides on the player and on Search. */
private fun Screen.barHidden(): Boolean = isPlayer() || this is Screen.Search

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
    is Screen.StreamEpisodes -> this.backTo
    is Screen.Series -> Screen.Home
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
    is Screen.StreamEpisodes -> 0.dp
    is Screen.Search -> 0.dp
    else -> 86.dp
}

private val PLAYER_EASE = CubicBezierEasing(0.22f, 0.9f, 0.3f, 1f)

class MainActivity : ComponentActivity() {
    // Phase 4: on Android 13+ a foreground service's notification stays invisible until this
    // permission is granted - the service still runs either way, so this is only ever cosmetic.
    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ThemeStore.init(applicationContext)
        DownloadManager.init(applicationContext)
        TelegramAuth.start(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            TGMediaTheme {
                val look = LocalAppLook.current
                Scaffold(modifier = Modifier.fillMaxSize(), containerColor = look.bg) { padding ->
                    val auth by TelegramAuth.state.collectAsState()
                    val allSeries by SeriesRepository.series.collectAsState()
                    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
                    var lastTab by remember { mutableStateOf(MainTab.Home) }

                    LaunchedEffect(auth) {
                        if (auth !is AuthState.Ready) {
                            screen = Screen.Home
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

                        // Loads all episodes of a group, then opens the player at the chosen one.
                        val playGroup: (SeriesGroup, Long?, Screen) -> Unit = { group, startId, backTo ->
                            ChannelRepository.fetchByIds(group.episodeIds) { items ->
                                val playable = items.filter { it.isVideo && it.videoFileId != 0 }
                                if (playable.isNotEmpty()) {
                                    val index = if (startId == null) {
                                        0
                                    } else {
                                        playable.indexOfFirst { it.messageId == startId }.coerceAtLeast(0)
                                    }
                                    screen = Screen.StreamEpisodes(
                                        seriesId = group.id,
                                        items = playable,
                                        startIndex = index,
                                        backTo = backTo,
                                        groupTitle = group.title,
                                        offline = false
                                    )
                                }
                            }
                        }

                        val context = LocalContext.current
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

                        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                            AnimatedContent(
                                targetState = screen,
                                modifier = Modifier.fillMaxSize(),
                                transitionSpec = {
                                    val toPlayer = targetState.isPlayer()
                                    val fromPlayer = initialState.isPlayer()
                                    if (toPlayer && !fromPlayer) {
                                        (slideInVertically(animationSpec = tween(500, easing = PLAYER_EASE)) { it } togetherWith ExitTransition.None)
                                            .apply { targetContentZIndex = 1f }
                                    } else if (fromPlayer && !toPlayer) {
                                        fadeIn(tween(160)) togetherWith slideOutVertically(animationSpec = tween(500, easing = PLAYER_EASE)) { it }
                                    } else {
                                        fadeIn(tween(160)) togetherWith fadeOut(tween(160))
                                    }
                                },
                                label = "screen"
                            ) { s ->
                                val bottom = Modifier.padding(bottom = s.bottomSpace())
                                when (s) {
                                    is Screen.Home -> HomeScreen(
                                        onOpenMenu = { screen = Screen.Me },
                                        onOpenSearch = { screen = Screen.Search },
                                        onOpenSeries = { id -> screen = Screen.Series(id) },
                                        onPlayGroup = { group, startId -> playGroup(group, startId, Screen.Home) },
                                        onEditFeatured = { screen = Screen.EditFeatured },
                                        onEditLatest = { screen = Screen.EditLatest },
                                        modifier = bottom
                                    )
                                    is Screen.Search -> SearchScreen(
                                        onBack = { screen = Screen.Home },
                                        onOpenSeries = { id -> screen = Screen.Series(id) },
                                        onPlayVideo = { fileId -> screen = Screen.Stream(fileId, Screen.Search) },
                                        modifier = bottom
                                    )
                                    is Screen.Stream -> {
                                        val items = ChannelRepository.videoItems()
                                        val startIndex = items.indexOfFirst { it.videoFileId == s.startFileId }.coerceAtLeast(0)
                                        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                                            StreamingPlayerScreen(
                                                items = items,
                                                startIndex = startIndex,
                                                onBack = { screen = s.backTo },
                                                modifier = Modifier
                                            )
                                        }
                                    }
                                    is Screen.SaveOffline -> Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                                        PlayerScreen(
                                            fileId = s.fileId,
                                            totalSizeHint = s.sizeBytes,
                                            title = s.title,
                                            onBack = { screen = s.backTo },
                                            modifier = Modifier
                                        )
                                    }
                                    is Screen.Settings -> SettingsScreen(
                                        onBack = { screen = Screen.Me },
                                        modifier = bottom
                                    )
                                    is Screen.Series -> SeriesScreen(
                                        seriesId = s.id,
                                        onBack = { screen = Screen.Home },
                                        onPlayEpisodes = { items, startIndex ->
                                            val title = allSeries.firstOrNull { it.id == s.id }?.title
                                            screen = Screen.StreamEpisodes(
                                                seriesId = s.id,
                                                items = items,
                                                startIndex = startIndex,
                                                backTo = Screen.Series(s.id),
                                                groupTitle = title,
                                                offline = false
                                            )
                                        },
                                        onSaveOffline = saveOffline,
                                        modifier = bottom
                                    )
                                    is Screen.StreamEpisodes -> Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                                        StreamingPlayerScreen(
                                            items = s.items,
                                            startIndex = s.startIndex,
                                            onBack = { screen = s.backTo },
                                            modifier = Modifier,
                                            groupId = s.seriesId,
                                            groupTitle = s.groupTitle,
                                            offline = s.offline,
                                            onOpenGroup = { id -> screen = Screen.Series(id) }
                                        )
                                    }
                                    is Screen.Downloads -> DownloadsScreen(
                                        onOpenGroup = { key -> screen = Screen.DownloadedGroup(key) },
                                        modifier = bottom
                                    )
                                    is Screen.DownloadedGroup -> DownloadedGroupScreen(
                                        groupKey = s.key,
                                        onBack = { screen = Screen.Downloads },
                                        onPlay = { items, startIndex, title ->
                                            screen = Screen.StreamEpisodes(
                                                seriesId = s.key,
                                                items = items,
                                                startIndex = startIndex,
                                                backTo = Screen.DownloadedGroup(s.key),
                                                groupTitle = title,
                                                offline = true
                                            )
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
                                        onPlayVideo = { fileId -> screen = Screen.Stream(fileId, Screen.AdminVideos) },
                                        onSaveOffline = saveOffline,
                                        onOpenSettings = { screen = Screen.Settings },
                                        onOpenSeries = { id -> screen = Screen.Series(id) }
                                    )
                                }
                            }

                            AnimatedVisibility(
                                visible = !screen.barHidden(),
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
                                                0.45f to look.bg.copy(alpha = 0.85f),
                                                1f to look.bg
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
                                        modifier = Modifier.padding(top = 6.dp, bottom = 14.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        AuthScreen(Modifier.padding(padding))
                    }
                }
            }
        }
    }
}
