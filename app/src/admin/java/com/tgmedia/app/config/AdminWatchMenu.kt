package com.tgmedia.app.config

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.theme.LocalAppLook

/**
 * The "⋮" menu next to the title on the Watch page (admin flavor only). This does not
 * reimplement any admin logic - it only gathers the three existing, unchanged composables
 * (AdminSeriesActions, AdminEditAction, AdminBadgeButton) into one menu instead of three
 * separate buttons on the old SeriesScreen/EpisodeRow.
 */
@Composable
fun AdminWatchMenu(series: SeriesGroup, currentEpisode: MediaItem, onGroupDeleted: () -> Unit) {
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    if (!isAdmin) return

    val look = LocalAppLook.current
    val badges by SeriesRepository.badges.collectAsState()
    val overrides by ConfigRepository.overrides.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }
    val currentTitle = overrides[currentEpisode.messageId]?.title?.takeIf { it.isNotBlank() }
        ?: currentEpisode.caption

    IconButton(onClick = { menuOpen = true }) {
        Icon(Icons.Filled.MoreVert, contentDescription = "Admin tools", tint = look.text)
    }
    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        Box(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
            AdminSeriesActions(series = series, onDeleted = onGroupDeleted)
        }
        Box(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
            AdminEditAction(messageId = currentEpisode.messageId, currentTitle = currentTitle)
        }
        Box(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
            AdminBadgeButton(messageId = currentEpisode.messageId, badge = badges[currentEpisode.messageId])
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
            AdminQualityButton(currentEpisode.messageId)
        }
    }
}
