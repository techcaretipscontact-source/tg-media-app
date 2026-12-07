package com.tgmedia.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.tgmedia.app.config.AdminChecker
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.AuthState
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.telegram.TelegramAuth
import com.tgmedia.app.ui.auth.AuthScreen
import com.tgmedia.app.ui.channel.ChannelScreen
import com.tgmedia.app.ui.components.MainTab
import com.tgmedia.app.ui.components.TabBar
import com.tgmedia.app.ui.downloads.DownloadsScreen
import com.tgmedia.app.ui.me.AppearanceScreen
import com.tgmedia.app.ui.me.MeScreen
import com.tgmedia.app.ui.player.PlayerScreen
import com.tgmedia.app.ui.player.StreamingPlayerScreen
import com.tgmedia.app.ui.series.SeriesScreen
import com.tgmedia.app.ui.settings.SettingsScreen
import com.tgmedia.app.ui.theme.LocalAppLook
import com.tgmedia.app.ui.theme.TGMediaTheme
import com.tgmedia.app.ui.theme.ThemeStore

sealed class Screen {
    data object ChannelList : Screen()
    data class Stream(val startFileId: Int) : Screen()
    data class SaveOffline(val fileId: Int, val sizeBytes: Long, val title: String) : Screen()
    data object Settings : Screen()
    data class Series(val id: String) : Screen()
    data class StreamEpisodes(val seriesId: String, val items: List<MediaItem>, val startIndex: Int) : Screen()
    data object Downloads : Screen()
    data object Me : Screen()
    data object Appearance : Screen()
}

private fun Screen.isPlayer(): Boolean =
    this is Screen.Stream || this is Screen.SaveOffline || this is Screen.StreamEpisodes

private fun Screen.tab(): MainTab = when (this) {
    is Screen.Downloads -> MainTab.Download
    is Screen.Me -> MainTab.Me
    is Screen.Appearance -> MainTab.Me
    else -> MainTab.Home
}

private fun Screen.backTarget(): Screen? = when (this) {
    is Screen.ChannelList -> null
    is Screen.Stream -> Screen.ChannelList
    is Screen.SaveOffline -> Screen.ChannelList
    is Screen.StreamEpisodes -> Screen.Series(this.seriesId)
    is Screen.Series -> Screen.ChannelList
    is Screen.Settings -> Screen.ChannelList
    is Screen.Downloads -> Screen.ChannelList
    is Screen.Me -> Screen.ChannelList
    is Screen.Appearance -> Screen.Me
}

private val PLAYER_EASE = CubicBezierEasing(0.22f, 0.9f, 0.3f, 1f)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ThemeStore.init(applicationContext)
        TelegramAuth.start(this)
        setContent {
            TGMediaTheme {
                val look = LocalAppLook.current
                Scaffold(modifier = Modifier.fillMaxSize(), containerColor = look.bg) { padding ->
                    val auth by TelegramAuth.state.collectAsState()
                    var screen by remember { mutableStateOf<Screen>(Screen.ChannelList) }
                    var lastTab by remember { mutableStateOf(MainTab.Home) }

                    LaunchedEffect(auth) {
                        if (auth !is AuthState.Ready) {
                            screen = Screen.ChannelList
                        } else {
                            AdminChecker.check()
                            ConfigRepository.refresh()
                            SeriesRepository.refresh()
                        }
                    }

                    if (auth is AuthState.Ready) {
                        val currentTab = if (screen.isPlayer()) lastTab else screen.tab()
                        SideEffect { lastTab = currentTab }

                        BackHandler(enabled = screen.backTarget() != null) {
                            val target = screen.backTarget()
                            if (target != null) {
                                screen = target
                            }
                        }

                        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                AnimatedContent(
                                    targetState = screen,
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
                                    when (s) {
                                        is Screen.ChannelList -> ChannelScreen(
                                            modifier = Modifier,
                                            onPlayVideo = { fileId -> screen = Screen.Stream(fileId) },
                                            onSaveOffline = { fileId, sizeBytes, title ->
                                                screen = Screen.SaveOffline(fileId, sizeBytes, title)
                                            },
                                            onOpenSettings = { screen = Screen.Settings },
                                            onOpenSeries = { id -> screen = Screen.Series(id) }
                                        )
                                        is Screen.Stream -> {
                                            val items = ChannelRepository.videoItems()
                                            val startIndex = items.indexOfFirst { it.videoFileId == s.startFileId }.coerceAtLeast(0)
                                            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                                                StreamingPlayerScreen(
                                                    items = items,
                                                    startIndex = startIndex,
                                                    onBack = { screen = Screen.ChannelList },
                                                    modifier = Modifier
                                                )
                                            }
                                        }
                                        is Screen.SaveOffline -> Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                                            PlayerScreen(
                                                fileId = s.fileId,
                                                totalSizeHint = s.sizeBytes,
                                                title = s.title,
                                                onBack = { screen = Screen.ChannelList },
                                                modifier = Modifier
                                            )
                                        }
                                        is Screen.Settings -> SettingsScreen(
                                            onBack = { screen = Screen.ChannelList },
                                            modifier = Modifier
                                        )
                                        is Screen.Series -> SeriesScreen(
                                            seriesId = s.id,
                                            onBack = { screen = Screen.ChannelList },
                                            onPlayEpisodes = { items, startIndex ->
                                                screen = Screen.StreamEpisodes(s.id, items, startIndex)
                                            },
                                            modifier = Modifier
                                        )
                                        is Screen.StreamEpisodes -> Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                                            StreamingPlayerScreen(
                                                items = s.items,
                                                startIndex = s.startIndex,
                                                onBack = { screen = Screen.Series(s.seriesId) },
                                                modifier = Modifier
                                            )
                                        }
                                        is Screen.Downloads -> DownloadsScreen(modifier = Modifier)
                                        is Screen.Me -> MeScreen(
                                            onOpenAppearance = { screen = Screen.Appearance },
                                            modifier = Modifier
                                        )
                                        is Screen.Appearance -> AppearanceScreen(
                                            onBack = { screen = Screen.Me },
                                            modifier = Modifier
                                        )
                                    }
                                }
                            }
                            AnimatedVisibility(
                                visible = !screen.isPlayer(),
                                enter = slideInVertically(animationSpec = tween(600, easing = PLAYER_EASE)) { it } +
                                    expandVertically(animationSpec = tween(600, easing = PLAYER_EASE)),
                                exit = slideOutVertically(animationSpec = tween(600, easing = PLAYER_EASE)) { it } +
                                    shrinkVertically(animationSpec = tween(600, easing = PLAYER_EASE))
                            ) {
                                TabBar(
                                    selected = currentTab,
                                    onSelect = { tab ->
                                        val target: Screen = when (tab) {
                                            MainTab.Home -> Screen.ChannelList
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
                    } else {
                        AuthScreen(Modifier.padding(padding))
                    }
                }
            }
        }
    }
}
