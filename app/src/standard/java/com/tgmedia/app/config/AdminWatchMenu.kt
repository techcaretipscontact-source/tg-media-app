package com.tgmedia.app.config

import androidx.compose.runtime.Composable
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.telegram.MediaItem

// Standard build: no admin tools on the Watch page.
@Composable
fun AdminWatchMenu(series: SeriesGroup, currentEpisode: MediaItem, onGroupDeleted: () -> Unit) {
}
