package com.tgmedia.app.ui.settings

import androidx.compose.foundation.layout.Box
import com.tgmedia.app.ui.theme.LocalAppLook
import com.tgmedia.app.ui.components.glassSurface
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tgmedia.app.BuildConfig
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.TdApi
import kotlin.coroutines.resume

private suspend fun send(f: TdApi.Function<*>): TdApi.Object? {
    return suspendCancellableCoroutine { cont ->
        TelegramAuth.request(f) { r -> cont.resume(r) }
    }
}

private data class FoundChannel(val id: Long, val title: String)

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var userId by remember { mutableStateOf<Long?>(null) }
    var userIdError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    var channels by remember { mutableStateOf<List<FoundChannel>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<FoundChannel?>(null) }

    LaunchedEffect(Unit) {
        val r = send(TdApi.GetMe())
        if (r is TdApi.User) {
            userId = r.id
        } else {
            userIdError = "Could not read your Telegram profile. Check your connection and reopen Settings."
        }
    }

    Column(modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        TextButton(onClick = onBack) { Text("Back") }
        Spacer(Modifier.height(8.dp))
        Text("Settings", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(24.dp))

        Box(modifier = Modifier.fillMaxWidth().glassSurface(LocalAppLook.current.radius)) {
            Column(Modifier.padding(16.dp)) {
                Text("Your Telegram User ID", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "This number identifies your Telegram account. Not a secret, keep it only for app configuration.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(16.dp))
                val id = userId
                if (userIdError != null) {
                    Text(userIdError ?: "", color = MaterialTheme.colorScheme.error)
                } else if (id == null) {
                    CircularProgressIndicator()
                } else {
                    CopyableValue(context, label = "User ID", value = id.toString())
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        Box(modifier = Modifier.fillMaxWidth().glassSurface(LocalAppLook.current.radius)) {
            Column(Modifier.padding(16.dp)) {
                Text("Config Channel Finder", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Finds the private channels you are a member of, so you can copy the one you want to use as the config channel.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(12.dp))

                Text(
                    "Config channel ID in this build: " + BuildConfig.TG_CONFIG_CHANNEL_ID,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    searching = true
                    searchError = null
                    channels = null
                    selected = null
                }) { Text("Find channels") }

                if (searching) {
                    LaunchedEffect(searching) {
                        val found = mutableListOf<FoundChannel>()
                        val loadResult = send(TdApi.LoadChats(TdApi.ChatListMain(), 100))
                        if (loadResult is TdApi.Error && loadResult.code != 404) {
                            searchError = (loadResult.message ?: "Could not load chats") + " (" + loadResult.code + ")"
                            searching = false
                            return@LaunchedEffect
                        }
                        val chatsResult = send(TdApi.GetChats(TdApi.ChatListMain(), 100))
                        if (chatsResult !is TdApi.Chats) {
                            searchError = "Could not read your chat list. Check your connection and try again."
                            searching = false
                            return@LaunchedEffect
                        }
                        for (chatId in chatsResult.chatIds) {
                            val chatResult = send(TdApi.GetChat(chatId))
                            if (chatResult is TdApi.Chat) {
                                val type = chatResult.type
                                if (type is TdApi.ChatTypeSupergroup && type.isChannel) {
                                    found.add(FoundChannel(chatResult.id, chatResult.title ?: "Untitled"))
                                }
                            }
                        }
                        channels = found
                        searching = false
                    }
                    Spacer(Modifier.height(12.dp))
                    CircularProgressIndicator()
                }

                searchError?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, color = MaterialTheme.colorScheme.error)
                }

                val list = channels
                if (list != null) {
                    Spacer(Modifier.height(12.dp))
                    if (list.isEmpty()) {
                        Text("No channels found. Make sure you are a member of the config channel.")
                    } else {
                        Text("Tap a channel to see its ID:", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        list.forEach { ch ->
                            Text(
                                ch.title,
                                modifier = Modifier.fillMaxWidth().clickable { selected = ch }.padding(vertical = 8.dp)
                            )
                        }
                    }
                }

                selected?.let { ch ->
                    Spacer(Modifier.height(12.dp))
                    Text("Selected: " + ch.title, style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    CopyableValue(context, label = "Chat ID", value = ch.id.toString())
                }
            }
        }
    }
}

@Composable
private fun CopyableValue(context: Context, label: String, value: String) {
    Text(value, style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(8.dp))
    Row {
        Button(onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, value))
        }) {
            Text("Copy")
        }
    }
}
