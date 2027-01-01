package com.tgmedia.app.config

import androidx.compose.runtime.Composable
import com.tgmedia.app.series.SeriesGroup

// Standard build: no group-editing UI.

@Composable
fun AdminGroupButton() {
}

@Composable
fun AdminGroupBar() {
}

@Composable
fun AdminGroupCardActions(series: SeriesGroup) {
}

@Composable
fun AdminQualityButton(main: Long) {
}

@Composable
fun AdminSeriesActions(series: SeriesGroup, onDeleted: () -> Unit) {
}
