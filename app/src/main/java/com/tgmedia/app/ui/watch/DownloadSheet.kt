package com.tgmedia.app.ui.watch

import com.tgmedia.app.ui.components.ambientGlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.tgmedia.app.ui.nameLines
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.IconButton
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.downloads.episodeName
import com.tgmedia.app.network.NetworkStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withTimeoutOrNull
import com.tgmedia.app.ui.components.glassGloss
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tgmedia.app.downloads.DownloadManager
import com.tgmedia.app.downloads.DownloadState
import com.tgmedia.app.downloads.EnqueueResult
import com.tgmedia.app.downloads.formatBytes
import com.tgmedia.app.series.QualityStore
import com.tgmedia.app.series.SeriesGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalContext
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.theme.LocalAppLook

/** One row's state in the sheet: whether it can be ticked, and why not when it can't. */
private sealed interface RowStatus {
    data object Selectable : RowStatus
    data class NotSaveable(val reason: String) : RowStatus
    data class AlreadyHandled(val label: String) : RowStatus
}

private data class EpisodeRow(
    // The main video's id; [item] may be another quality of it.
    val id: Long,
    val name: String,
    val quality: String?,
    val item: MediaItem,
    val label: String,
    val status: RowStatus,
    val season: Int?,
    // The picked quality's label when this episode does not have it, otherwise null.
    val missing: String?
)

/**
 * The Download list, shown under the player so the video keeps playing. It closes only with the X
 * button or Back. Every time it opens it loads fresh from Telegram and counts 0..100%; nothing is
 * kept from the last time.
 */
@Composable
fun DownloadSheet(
    series: SeriesGroup,
    episodeIds: List<Long>,
    onDismiss: () -> Unit,
    onDownloadStarted: (Set<Long>) -> Unit,
    modifier: Modifier = Modifier
) {
    val look = LocalAppLook.current
    val online by NetworkStatus.online.collectAsState()
    var episodes by remember(episodeIds) { mutableStateOf<List<MediaItem>?>(null) }
    var percent by remember(episodeIds) { mutableStateOf(0) }
    var target by remember(episodeIds) { mutableStateOf(0) }
    var failed by remember(episodeIds) { mutableStateOf(false) }
    var attempt by remember(episodeIds) { mutableStateOf(0) }

    BackHandler { onDismiss() }

    // Moves quickly towards the real progress.
    LaunchedEffect(episodeIds, attempt) {
        while (percent < 100) {
            if (percent < target) percent += (target - percent + 3) / 4
            delay(16)
        }
    }

    LaunchedEffect(episodeIds, attempt, online) {
        if (!online || episodes != null) return@LaunchedEffect
        failed = false
        val result = withTimeoutOrNull(45_000L) {
            val groups = CompletableDeferred<Boolean>()
            SeriesRepository.refresh { groups.complete(it) }
            groups.await()
            target = maxOf(target, 20)
            val titles = CompletableDeferred<Boolean>()
            ConfigRepository.refresh { titles.complete(it) }
            titles.await()
            target = maxOf(target, 40)

            val wanted = episodeIds.flatMap { id ->
                listOf(id) + QualityStore.sets[id].orEmpty().map { it.messageId }
            }.distinct()
            val chunks = wanted.chunked(maxOf(1, (wanted.size + 5) / 6))
            val all = ArrayList<MediaItem>()
            chunks.forEachIndexed { index, chunk ->
                val part = CompletableDeferred<List<MediaItem>>()
                ChannelRepository.fetchByIds(chunk) { part.complete(it) }
                all.addAll(part.await())
                target = maxOf(target, 40 + 60 * (index + 1) / chunks.size)
            }
            all
        }
        if (result.isNullOrEmpty()) {
            failed = true
        } else {
            target = 100
            while (percent < 100) delay(20)
            episodes = result
        }
    }

    // Only which video is in which state, so download progress does not redraw this list.
    val states by remember {
        DownloadManager.entries
            .map { list -> list.associate { it.videoId to (it.state to it.quality) } }
            .distinctUntilChanged()
    }.collectAsState(initial = DownloadManager.entries.value.associate { it.videoId to (it.state to it.quality) })
    val badges by SeriesRepository.badges.collectAsState()
    // Keyed by messageId; only rows that are RowStatus.Selectable ever get an entry here.
    val selected = remember(episodeIds) { mutableStateMapOf<Long, Boolean>() }

    val overrides by ConfigRepository.overrides.collectAsState()

    val context = LocalContext.current
    var pickedHeight by remember { mutableStateOf(QualityStore.preferredHeight(context)) }

    // null means All Seasons.
    var pickedSeason by remember(episodeIds) { mutableStateOf<Int?>(null) }

    Column(modifier = modifier.background(look.bg).ambientGlow(look)) {
        val loaded = episodes
        if (loaded == null) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = series.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = look.text,
                    modifier = Modifier.weight(1f).padding(horizontal = 20.dp)
                )
                CloseButton(onDismiss)
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when {
                    !online -> Text("No Internet Connection", color = look.text)
                    failed -> {
                        Text("Could not load the episodes.", color = look.text)
                        TextButton(onClick = {
                            percent = 0
                            target = 0
                            attempt++
                        }) { Text("Retry") }
                    }
                    else -> {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("Loading..." + percent + "%", color = look.textSecondary)
                    }
                }
            }
            return@Column
        }

        val byId = loaded.associateBy { it.messageId }
        // Numbers for every id in the group - including one that failed to load - so Total/Missing
        // EP reflect the group's real numbering, not just what happened to load this time.
        val numberOf = episodeIds.mapIndexed { index, id -> id to (badges[id]?.episode ?: byId[id]?.number?.episode ?: (index + 1)) }.toMap()
        val allNumbers = numberOf.values.toList()

        // The qualities on offer across this group, best first.
        val choices = episodeIds.flatMap { QualityStore.sets[it].orEmpty() }
            .filter { byId[it.messageId] != null }
            .distinctBy { it.height }
            .sortedByDescending { it.height }
        val current = QualityStore.closest(choices, pickedHeight)

        val rows = episodeIds.mapNotNull { id ->
            val main = byId[id] ?: return@mapNotNull null
            // The picked quality, or the closest one this episode has.
            val options = QualityStore.sets[id].orEmpty().filter { byId[it.messageId]?.canBeSaved == true }
            // The picked quality, else the next higher one, else the closest lower one.
            val wantedHeight = current?.height ?: pickedHeight
            val variant = options.filter { it.height >= wantedHeight }.minByOrNull { it.height }
                ?: QualityStore.closest(options, wantedHeight)
            val item = variant?.let { byId[it.messageId] } ?: main
            val number = numberOf.getValue(id)
            val saved = states[id]
            val existing = saved?.first
            fun withQuality(text: String) = listOfNotNull(text, saved?.second).joinToString(" · ")
            val missing = current?.takeIf { choices.size > 1 && variant?.height != it.height }?.label
            val status = when {
                !item.canBeSaved -> RowStatus.NotSaveable("Not available to save")
                existing == DownloadState.Done -> RowStatus.AlreadyHandled(withQuality("Downloaded"))
                existing == DownloadState.Running -> RowStatus.AlreadyHandled(withQuality("Downloading"))
                existing == DownloadState.Queued -> RowStatus.AlreadyHandled(withQuality("Queued"))
                else -> RowStatus.Selectable
            }
            val label = badges[id]?.label() ?: main.number?.label() ?: "EP $number"
            EpisodeRow(id = id, name = main.caption, quality = variant?.label, item = item, label = label, status = status,
                season = badges[id]?.season ?: main.number?.season, missing = missing)
        }

        val totalRange = rangeLabel(allNumbers)
        val missingRange = missingLabel(allNumbers)
        val selectedRows = rows.filter { it.status == RowStatus.Selectable && selected[it.id] == true }
        val selectedSize = selectedRows.sumOf { it.item.sizeBytes }

        val seasons = rows.mapNotNull { it.season }.distinct().sorted()
        val season = pickedSeason?.takeIf { it in seasons }
        val shownRows = if (season == null) rows else rows.filter { it.season == season }
        // Select All works on the shown season; ticks in other seasons stay.
        val selectableRows = shownRows.filter { it.status == RowStatus.Selectable }
        val allSelected = selectableRows.isNotEmpty() &&
            selectableRows.all { selected[it.id] == true }

        val warningOnAll = selectableRows.any { it.missing != null }
        val warningSelected = selectedRows.any { it.missing != null }
        val warning = warningColor()

        Column(modifier = Modifier.fillMaxSize()) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
            Text(
                text = series.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = look.text,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            val summary = buildString {
                append("Total EP: ").append(totalRange ?: "-")
                append(" · Selected EP: ").append(selectedRows.size)
                if (missingRange != null) {
                    append(" · Missing EP: ").append(missingRange)
                }
            }
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = look.textSecondary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            }
            CloseButton(onDismiss)
            }
            HorizontalDivider(color = look.text.copy(alpha = 0.08f), modifier = Modifier.padding(top = 8.dp))

            if (seasons.size >= 2) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { pickedSeason = null }) {
                        Text(if (season == null) "✓ All Seasons" else "All Seasons")
                    }
                    seasons.forEach { s ->
                        TextButton(onClick = { pickedSeason = s }) {
                            Text(if (season == s) "✓ Season $s" else "Season $s")
                        }
                    }
                }
            }

            if (choices.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Quality", color = look.textSecondary, modifier = Modifier.padding(horizontal = 8.dp))
                    choices.forEach { c ->
                        TextButton(onClick = {
                            pickedHeight = c.height
                            QualityStore.setPreferredHeight(context, c.height)
                        }) {
                            Text(if (c.height == current?.height) "✓ " + c.label else c.label)
                        }
                    }
                }
            }

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(shownRows, key = { it.id }) { row ->
                    EpisodeRowView(
                        row = row,
                        checked = selected[row.id] == true,
                        onToggle = { checkedNow -> selected[row.id] = checkedNow }
                    )
                }
            }

            HorizontalDivider(color = look.text.copy(alpha = 0.08f))

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    enabled = selectableRows.isNotEmpty(),
                    onClick = {
                        val select = !allSelected
                        for (row in selectableRows) {
                            selected[row.id] = select
                        }
                    }
                ) {
                    val name = if (allSelected) "Deselect All" else "Select All"
                    if (warningOnAll) Text("⚠ " + name, color = warning, fontWeight = FontWeight.Bold)
                    else Text(name)
                }

                val canDownload = selectedRows.isNotEmpty()
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            when {
                                !canDownload -> look.text.copy(alpha = 0.12f)
                                warningSelected -> warning
                                else -> look.accent
                            }
                        )
                        .glassGloss(999.dp)
                        .clickable(enabled = canDownload) {
                            onDismiss()
                            // In small steps, so a long list does not stop the screen.
                            MainScope().launch {
                            val batch = mutableSetOf<Long>()
                            selectedRows.forEachIndexed { index, row ->
                                if (index % 5 == 4) yield()
                                val result = DownloadManager.enqueue(
                                    row.item.videoFileId,
                                    row.item.sizeBytes,
                                    episodeName(
                                        row.label,
                                        overrides[row.id]?.title?.takeIf { it.isNotBlank() } ?: row.name
                                    )
                                )
                                // NotEnoughSpace/AlreadyQueued/etc can still happen here (e.g. the
                                // combined size of a big batch outruns free space partway through);
                                // only ids that were actually Added join the batch the panel tracks.
                                if (result == EnqueueResult.Added) {
                                    batch.add(row.item.messageId)
                                }
                            }
                            if (batch.isNotEmpty()) {
                                onDownloadStarted(batch)
                            }
                            }
                        }
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = (if (warningSelected) "⚠ " else "") +
                            if (canDownload) formatBytes(selectedSize) + " Download" else "Download",
                        color = when {
                            !canDownload -> look.textSecondary
                            warningSelected -> onWarningColor()
                            else -> look.onAccent
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

/** Orange that stays readable on Light, Dark and Amoled backgrounds. */
@Composable
private fun warningColor(): Color =
    if (LocalAppLook.current.bg.luminance() > 0.5f) Color(0xFFC25100) else Color(0xFFFFB020)

/** Text or tick drawn on top of [warningColor]. */
@Composable
private fun onWarningColor(): Color =
    if (LocalAppLook.current.bg.luminance() > 0.5f) Color.White else Color(0xFF111111)

@Composable
private fun CloseButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.padding(end = 8.dp)) {
        Icon(Icons.Filled.Close, contentDescription = "Close", tint = LocalAppLook.current.text)
    }
}

@Composable
private fun EpisodeRowView(row: EpisodeRow, checked: Boolean, onToggle: (Boolean) -> Unit) {
    val look = LocalAppLook.current
    val status = row.status
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            val titleLine = row.label + (row.name.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
            Text(text = titleLine, color = look.text, style = MaterialTheme.typography.bodyMedium, maxLines = nameLines(1))
            val secondLine = when (status) {
                is RowStatus.NotSaveable -> status.reason
                is RowStatus.AlreadyHandled -> status.label
                RowStatus.Selectable -> listOfNotNull(row.quality, formatBytes(row.item.sizeBytes)).joinToString(" · ")
            }
            val missing = row.missing.takeIf { status == RowStatus.Selectable }
            Text(
                text = if (missing != null) "⚠ $missing not available · $secondLine" else secondLine,
                color = if (missing != null) warningColor() else look.textSecondary,
                fontWeight = if (missing != null) FontWeight.Bold else null,
                style = MaterialTheme.typography.bodySmall
            )
        }
        when (status) {
            RowStatus.Selectable -> Checkbox(
                checked = checked,
                onCheckedChange = onToggle,
                colors = if (row.missing != null) CheckboxDefaults.colors(
                    checkedColor = warningColor(), uncheckedColor = warningColor(), checkmarkColor = onWarningColor()
                ) else CheckboxDefaults.colors(checkedColor = look.accent, checkmarkColor = look.onAccent)
            )
            is RowStatus.AlreadyHandled -> Icon(Icons.Filled.Check, contentDescription = status.label, tint = look.accent)
            is RowStatus.NotSaveable -> Unit
        }
    }
}

/** "1-13" style range over a non-empty list of episode numbers, or null if the list is empty. */
private fun rangeLabel(numbers: List<Int>): String? {
    if (numbers.isEmpty()) return null
    val lo = numbers.min()
    val hi = numbers.max()
    return if (lo == hi) lo.toString() else "$lo-$hi"
}

/** Comma-separated gaps in [numbers]' sequence (e.g. "5, 9"), or null when there are none. */
private fun missingLabel(numbers: List<Int>): String? {
    if (numbers.isEmpty()) return null
    val have = numbers.toSet()
    val lo = numbers.min()
    val hi = numbers.max()
    val gaps = (lo..hi).filter { it !in have }
    return if (gaps.isEmpty()) null else gaps.joinToString(", ")
}
