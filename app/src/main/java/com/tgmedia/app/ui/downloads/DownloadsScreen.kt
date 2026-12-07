package com.tgmedia.app.ui.downloads

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.ui.components.GlassCard
import com.tgmedia.app.ui.components.ScreenTopBar
import com.tgmedia.app.ui.theme.LocalAppLook

@Composable
fun DownloadsScreen(modifier: Modifier = Modifier) {
    val look = LocalAppLook.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        ScreenTopBar(title = "Downloads", onBack = null)
        Spacer(Modifier.height(14.dp))
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Nothing here yet", color = look.text, fontSize = 16.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Downloaded videos will appear here. You can still use Save offline on any video.",
                    color = look.textSecondary,
                    fontSize = 13.sp
                )
            }
        }
    }
}
