package com.tgmedia.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.tgmedia.app.telegram.AuthState
import com.tgmedia.app.telegram.TelegramAuth
import com.tgmedia.app.ui.auth.AuthScreen
import com.tgmedia.app.ui.channel.ChannelScreen
import com.tgmedia.app.ui.theme.TGMediaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        TelegramAuth.start(this)
        setContent {
            TGMediaTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
                    val auth by TelegramAuth.state.collectAsState()
                    if (auth is AuthState.Ready) {
                        ChannelScreen(Modifier.padding(padding))
                    } else {
                        AuthScreen(Modifier.padding(padding))
                    }
                }
            }
        }
    }
}
