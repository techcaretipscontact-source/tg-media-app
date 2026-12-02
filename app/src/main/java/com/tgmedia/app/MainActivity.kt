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
import com.tgmedia.app.telegram.AuthState
import com.tgmedia.app.telegram.TelegramAuth
import com.tgmedia.app.ui.auth.AuthScreen
import com.tgmedia.app.ui.channel.ChannelScreen
import com.tgmedia.app.ui.player.PlayerScreen
import com.tgmedia.app.ui.player.StreamingPlayerScreen
import com.tgmedia.app.ui.theme.TGMediaTheme

sealed class Screen {
    data object ChannelList : Screen()
    data class DownloadPlayer(val fileId: Int, val sizeBytes: Long, val title: String) : Screen()
    data class StreamPlayer(val fileId: Int, val sizeBytes: Long, val title: String) : Screen()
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
                        if (auth !is AuthState.Ready) screen = Screen.ChannelList
                    }

                    if (auth is AuthState.Ready) {
                        when (val s = screen) {
                            is Screen.ChannelList -> ChannelScreen(
                                modifier = Modifier.padding(padding),
                                onOpenVideo = { fileId, sizeBytes, title ->
                                    screen = Screen.DownloadPlayer(fileId, sizeBytes, title)
                                },
                                onStreamVideo = { fileId, sizeBytes, title ->
                                    screen = Screen.StreamPlayer(fileId, sizeBytes, title)
                                }
                            )
                            is Screen.DownloadPlayer -> PlayerScreen(
                                fileId = s.fileId,
                                totalSizeHint = s.sizeBytes,
                                title = s.title,
                                onBack = { screen = Screen.ChannelList },
                                modifier = Modifier.padding(padding)
                            )
                            is Screen.StreamPlayer -> StreamingPlayerScreen(
                                fileId = s.fileId,
                                sizeHint = s.sizeBytes,
                                title = s.title,
                                onBack = { screen = Screen.ChannelList },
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
