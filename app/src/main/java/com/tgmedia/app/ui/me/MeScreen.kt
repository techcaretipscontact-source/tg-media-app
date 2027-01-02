package com.tgmedia.app.ui.me

import com.tgmedia.app.ui.components.LocalBarSpace
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import com.tgmedia.app.ui.components.glassChip
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.config.AdminToolsCard
import com.tgmedia.app.telegram.TelegramAuth
import com.tgmedia.app.ui.components.GlassCard
import com.tgmedia.app.ui.components.GlassIconButton
import com.tgmedia.app.ui.components.plainClickable
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.ui.theme.LocalAppLook
import org.drinkless.tdlib.TdApi

@Composable
fun MeScreen(
    onOpenAppearance: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenAdminVideos: () -> Unit = {},
    onOpenFinder: () -> Unit = {}
) {
    val look = LocalAppLook.current
    var confirmLogout by remember { mutableStateOf(false) }
    var userName by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        TelegramAuth.request(TdApi.GetMe()) { r ->
            if (r is TdApi.User) {
                userName = (r.firstName + " " + r.lastName).trim()
            }
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("Log out?") },
            text = { Text("All downloaded videos and saved watch positions will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    TelegramAuth.logout()
                }) { Text("Log out") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text("Cancel") }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .rubberBand()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.End
        ) {
            GlassIconButton(onClick = onOpenAppearance) {
                Icon(Icons.Filled.Settings, contentDescription = "Appearance", tint = look.text)
            }
        }
        Spacer(Modifier.height(12.dp))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val initial = (userName?.firstOrNull() ?: 'A').uppercaseChar().toString()
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(listOf(look.accent, look.accent.copy(alpha = 0.6f)))
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(initial, color = look.onAccent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = userName?.ifBlank { "Account" } ?: "Account",
                        color = look.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text("Signed in", color = look.textSecondary, fontSize = 12.sp)
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .plainClickable { confirmLogout = true }
                        .clip(CircleShape)
                        .glassChip(999.dp, look.text.copy(alpha = 0.12f))
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Log out", color = look.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        AdminToolsCard(onOpenVideos = onOpenAdminVideos, onOpenFinder = onOpenFinder)

        Spacer(Modifier.height(24.dp + LocalBarSpace.current))
    }
}
