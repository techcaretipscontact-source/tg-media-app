package com.tgmedia.app.config

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.ui.components.GlassCard
import com.tgmedia.app.ui.components.pressable
import com.tgmedia.app.ui.theme.LocalAppLook

/** Shown on the Me screen, only for the admin. */
@Composable
fun AdminToolsCard(onOpenVideos: () -> Unit, onOpenFinder: () -> Unit) {
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    if (!isAdmin) return
    val look = LocalAppLook.current

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("Admin tools", color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            ToolRow("All videos (create groups)", onOpenVideos)
            ToolRow("Config channel finder", onOpenFinder)
        }
    }
}

@Composable
private fun ToolRow(label: String, onClick: () -> Unit) {
    val look = LocalAppLook.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = look.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = look.textSecondary)
    }
}
