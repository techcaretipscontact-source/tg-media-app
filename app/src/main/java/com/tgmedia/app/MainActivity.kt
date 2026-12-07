package com.tgmedia.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.tgmedia.app.config.AdminChecker
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.AuthState
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.telegram.TelegramAuth
import com.tgmedia.app.ui.auth.AuthScreen
import com.tgmedia.app.ui.channel.ChannelScreen
import com.tgmedia.app.ui.player.PlayerScreen
import com.tgmedia.app.ui.player.StreamingPlayerScreen
import com.tgmedia.app.ui.series.SeriesScreen
import com.tgmedia.app.ui.settings.SettingsScreen
import com.tgmedia.app.ui.theme.TGMediaTheme

sealed class Screen {
    data object ChannelList : Screen()
    data class Stream(val startFileId: Int) : Screen()
    data class SaveOffline(val fileId: Int, val sizeBytes: Long, val title: String) : Screen()
    data object Settings : Screen()
    data class Series(val id: String) : Screen()
    data class StreamEpisodes(val seriesId: String, val items: List<MediaItem>, val startIndex: Int) : Screen()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        TelegramAuth.start(this)
        setContent {
            TGMediaTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
                    val auth by TelegramAuth.state.collectAsState()
                    var screen by remember { mutableStateOf<Screen>(Screen.ChannelList) }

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
                        when (val s = screen) {
                            is Screen.ChannelList -> ChannelScreen(
                                modifier = Modifier.padding(padding),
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
                                StreamingPlayerScreen(
                                    items = items,
                                    startIndex = startIndex,
                                    onBack = { screen = Screen.ChannelList },
                                    modifier = Modifier.padding(padding)
                                )
                            }
                            is Screen.SaveOffline -> PlayerScreen(
                                fileId = s.fileId,
                                totalSizeHint = s.sizeBytes,
                                title = s.title,
                                onBack = { screen = Screen.ChannelList },
                                modifier = Modifier.padding(padding)
                            )
                            is Screen.Settings -> SettingsScreen(
                                onBack = { screen = Screen.ChannelList },
                                modifier = Modifier.padding(padding)
                            )
                            is Screen.Series -> SeriesScreen(
                                seriesId = s.id,
                                onBack = { screen = Screen.ChannelList },
                                onPlayEpisodes = { items, startIndex ->
                                    screen = Screen.StreamEpisodes(s.id, items, startIndex)
                                },
                                modifier = Modifier.padding(padding)
                            )
                            is Screen.StreamEpisodes -> StreamingPlayerScreen(
                                items = s.items,
                                startIndex = s.startIndex,
                                onBack = { screen = Screen.Series(s.seriesId) },
                                modifier = Modifier.padding(padding)
                            )
                        }
                    } else {
                        AuthScreen(Modifier.padding(padding))
                    }
                }
            }
        }
    }
}
