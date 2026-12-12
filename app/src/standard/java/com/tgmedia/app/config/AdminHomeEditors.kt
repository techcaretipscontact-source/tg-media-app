package com.tgmedia.app.config

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.tgmedia.app.series.EpisodeBadge

// Standard build: no editing screens.

@Composable
fun AdminHomeEditButton(label: String, onClick: () -> Unit) {
}

@Composable
fun AdminBadgeButton(messageId: Long, badge: EpisodeBadge?) {
}

@Composable
fun AdminFeaturedEditor(onBack: () -> Unit, modifier: Modifier = Modifier) {
}

@Composable
fun AdminLatestEditor(onBack: () -> Unit, modifier: Modifier = Modifier) {
}
