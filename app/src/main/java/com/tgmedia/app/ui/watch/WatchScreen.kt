package com.tgmedia.app.ui.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.widget.Toast
import com.tgmedia.app.config.AdminWatchMenu
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.ChannelState
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.components.pressable
import com.tgmedia.app.ui.player.StreamingPlayerScreen
import com.tgmedia.app.ui.theme.LocalAppLook

/**
 * The Watch page: replaces the old SeriesScreen + the group-based StreamEpisodes flow. Loads the
 * group's episodes itself (or takes already-downloaded ones directly when [offline]) and hosts
 * [StreamingPlayerScreen], which still owns the season dropdown/chips/suggestions/admin-menu
 * placement and all of the player logic - this screen only decides WHAT to pass it.
 */
@Composable
fun WatchScreen(
    groupId: String?,
    startMessageId: Long?,
    offline: Boolean,
    offlineItems: List<MediaItem>?,
    offlineTitle: String?,
    onBack: () -> Unit,
    onOpenGroup: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (offline) {
        val items = offlineItems
        if (items.isNullOrEmpty()) {
            NotFoundBox(onBack, modifier)
            return
        }
        val startIndex = items.indexOfFirst { it.messageId == startMessageId }.takeIf { it >= 0 } ?: 0
        StreamingPlayerScreen(
            items = items,
            startIndex = startIndex,
            onBack = onBack,
            modifier = modifier,
            groupId = null,
            groupTitle = offlineTitle,
            offline = true,
            onOpenGroup = {},
            // A single downloaded video (no real group) hides season/chips/suggestions/admin menu;
            // a downloaded multi-episode group still shows season/chips (suggestions stay hidden,
            // and the Download button too, because `offline = true` already covers both below).
            showGroupUi = items.size > 1,
            useContinuePlayOverlay = true
        )
        return
    }

    if (groupId == null) {
        NotFoundBox(onBack, modifier)
        return
    }

    val allSeries by SeriesRepository.series.collectAsState()
    val series = allSeries.firstOrNull { it.id == groupId }

    if (series == null) {
        NotFoundBox(onBack, modifier)
        return
    }

    var episodes by remember(series.episodeIds) { mutableStateOf<List<MediaItem>?>(null) }
    LaunchedEffect(series.episodeIds) {
        ChannelRepository.fetchByIds(series.episodeIds) { list -> episodes = list }
    }

    val loaded = episodes
    if (loaded == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val playable = loaded.filter { it.isVideo && it.videoFileId != 0 }
    if (playable.isEmpty()) {
        ErrorBox(onBack, "Could not load the episodes. Go back, tap Refresh and open the group again.", modifier)
        return
    }

    val startIndex = playable.indexOfFirst { it.messageId == startMessageId }.takeIf { it >= 0 } ?: 0
    val channelState by ChannelRepository.state.collectAsState()
    val protectedContent = (channelState as? ChannelState.Ready)?.protectedContent ?: false
    val anySaveable = playable.any { it.canBeSaved }
    val downloadVisible = !protectedContent && anySaveable

    StreamingPlayerScreen(
        items = playable,
        startIndex = startIndex,
        onBack = onBack,
        modifier = modifier,
        groupId = series.id,
        groupTitle = series.title,
        offline = false,
        onOpenGroup = onOpenGroup,
        showGroupUi = true,
        useContinuePlayOverlay = true,
        adminMenuSlot = { current ->
            AdminWatchMenu(series = series, currentEpisode = current, onGroupDeleted = onBack)
        },
        downloadSlot = {
            // Part A: visible placeholder only - Part B replaces this with the real bottom sheet.
            if (downloadVisible) {
                DownloadPlaceholderButton()
            }
        }
    )
}

@Composable
private fun DownloadPlaceholderButton() {
    val look = LocalAppLook.current
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(look.accent)
            .pressable {
                Toast.makeText(context, "Download - coming soon", Toast.LENGTH_SHORT).show()
            }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Filled.Download, contentDescription = "Download", tint = look.onAccent, modifier = Modifier.size(20.dp))
        Text("Download", color = look.onAccent, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    }
}

@Composable
private fun NotFoundBox(onBack: () -> Unit, modifier: Modifier = Modifier) {
    ErrorBox(onBack, "This group no longer exists.", modifier)
}

@Composable
private fun ErrorBox(onBack: () -> Unit, message: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxSize().padding(16.dp)) {
        TextButton(onClick = onBack) { Text("Back") }
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
