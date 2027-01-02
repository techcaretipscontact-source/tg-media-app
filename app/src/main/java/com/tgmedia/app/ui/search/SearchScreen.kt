package com.tgmedia.app.ui.search

import org.json.JSONArray
import com.tgmedia.app.ui.home.rememberCover
import com.tgmedia.app.ui.components.pressableTile
import com.tgmedia.app.ui.components.PosterImage
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.QualityStore
import com.tgmedia.app.series.GroupKind
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import android.content.Context
import com.tgmedia.app.ui.nameLines
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.ChannelState
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.channel.ThumbnailImage
import com.tgmedia.app.ui.components.GlassIconButton
import com.tgmedia.app.ui.components.glassSurface
import com.tgmedia.app.ui.components.TouchKind
import com.tgmedia.app.ui.components.glassPressable
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.ui.theme.LocalAppLook
import kotlinx.coroutines.delay

/** The list a video was opened from, so Next stays inside the search results. */
object SearchQueue {
    var items: List<MediaItem> = emptyList()
}

private val FILTERS = listOf("All", "Series", "Movies", "FanDub", "Videos")

private object SearchHistory {
    private const val PREFS = "search_history"
    private const val KEY = "list"
    private const val MAX = 8

    fun read(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { a.getString(it) }
        }.getOrDefault(emptyList())
    }

    fun write(context: Context, list: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, JSONArray(list.take(MAX)).toString()).apply()
    }
}

/** True when every typed word is somewhere in the text, in any order. */
private fun matches(text: String, words: List<String>): Boolean = words.all { text.contains(it, ignoreCase = true) }

private fun highlighted(text: String, words: List<String>, color: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    for (w in words) {
        var at = text.indexOf(w, ignoreCase = true)
        while (at >= 0) {
            addStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold), at, at + w.length)
            at = text.indexOf(w, at + w.length, ignoreCase = true)
        }
    }
}

/** Search bar, filters, then matching groups as posters and matching videos from the channel. */
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onOpenSeries: (String) -> Unit,
    onPlayVideo: (fileId: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val look = LocalAppLook.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val state by ChannelRepository.state.collectAsState()
    val series by SeriesRepository.series.collectAsState()
    val overrides by ConfigRepository.overrides.collectAsState()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    var history by remember { mutableStateOf(SearchHistory.read(context)) }
    val focus = remember { FocusRequester() }

    val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val typing = words.isNotEmpty()
    val ready = state as? ChannelState.Ready

    fun saveSearch(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        history = (listOf(t) + history.filter { !it.equals(t, ignoreCase = true) }).take(8)
        SearchHistory.write(context, history)
    }

    LaunchedEffect(Unit) {
        focus.requestFocus()
        if (ChannelRepository.state.value is ChannelState.Idle) ChannelRepository.connect()
    }
    // Names are matched on the phone (edited names too), so the whole channel list is read, page by page.
    val connected = ready != null
    LaunchedEffect(typing, connected) {
        if (!typing || !connected) return@LaunchedEffect
        if ((ChannelRepository.state.value as? ChannelState.Ready)?.query?.isNotEmpty() == true) {
            ChannelRepository.search("")
        }
        while (true) {
            val now = ChannelRepository.state.value as? ChannelState.Ready ?: break
            if (now.endReached) break
            // After an error nothing more is asked until Retry.
            if (!now.loadingMore && now.error == null) ChannelRepository.loadMore()
            delay(200)
        }
    }

    val kind = when (filter) {
        "Series" -> GroupKind.SERIES
        "Movies" -> GroupKind.MOVIE
        "FanDub" -> GroupKind.FANDUB
        else -> null
    }
    val groups = when {
        filter == "Videos" -> emptyList()
        else -> series.filter { (kind == null || it.kind == kind) && matches(it.title, words) }
    }
    val videos = if (!typing || (filter != "All" && filter != "Videos")) emptyList() else {
        ready?.items.orEmpty().filter {
            it.isVideo && it.videoFileId != 0 && !QualityStore.isCopy(it.messageId) &&
                matches((overrides[it.messageId]?.title ?: "") + " " + it.caption, words)
        }
    }
    val shownGroups = if (typing) groups else groups.take(9)
    val needsVideos = typing && (filter == "All" || filter == "Videos")

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassIconButton(onClick = onBack, size = 48.dp) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = look.text)
            }
            Spacer(Modifier.width(12.dp))
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .glassSurface(look.radius)
                    .background(look.text.copy(alpha = 0.06f), RoundedCornerShape(look.radius))
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = look.textSecondary)
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("Search", color = look.textSecondary, fontSize = 16.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = look.text, fontSize = 16.sp),
                        cursorBrush = SolidColor(look.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            saveSearch(query)
                            focusManager.clearFocus()
                        }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus)
                    )
                }
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier.clickable {
                            query = ""
                            focus.requestFocus()
                        }.padding(8.dp)
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear", tint = look.text)
                    }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 10.dp)) {
            FILTERS.forEach { name ->
                val on = name == filter
                Box(
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .background(if (on) look.accent else look.text.copy(alpha = 0.08f), RoundedCornerShape(999.dp))
                        .clickable { filter = name }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(name, color = if (on) look.onAccent else look.text, fontSize = 13.sp)
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().rubberBand(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!typing && history.isNotEmpty()) {
                item(key = "historyTitle") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Recent searches", color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            history = emptyList()
                            SearchHistory.write(context, history)
                        }) { Text("Clear all") }
                    }
                }
                items(history, key = { "h_" + it }) { old ->
                    Text(
                        old,
                        color = look.textSecondary,
                        fontSize = 14.sp,
                        modifier = Modifier.fillMaxWidth().clickable { query = old }.padding(vertical = 8.dp)
                    )
                }
            }
            if (shownGroups.isNotEmpty()) {
                item(key = "groupsTitle") {
                    val name = if (typing) "Series and movies" else if (filter == "All") "New" else "New " + filter
                    Text(name, color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                items(shownGroups.chunked(3), key = { "g_" + it.first().id }) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { g ->
                            SearchPoster(g, words, Modifier.weight(1f)) {
                                saveSearch(query)
                                onOpenSeries(g.id)
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            if (videos.isNotEmpty()) {
                item(key = "videosTitle") {
                    Text("Videos", color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                items(videos, key = { "v_" + it.messageId }) { v ->
                    VideoRow(v, overrides[v.messageId]?.title, overrides[v.messageId]?.thumbnailFileId ?: 0, words) {
                        saveSearch(query)
                        SearchQueue.items = videos
                        onPlayVideo(v.videoFileId)
                    }
                }
            }
            // What the video search is doing, then "No results" only once it has really finished.
            val failed = (state as? ChannelState.Failed)?.message ?: ready?.error
            when {
                needsVideos && failed != null -> item(key = "error") {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Could not search videos. " + failed, color = look.textSecondary, fontSize = 14.sp)
                        TextButton(onClick = {
                            if (ready != null) ChannelRepository.loadMore() else ChannelRepository.connect()
                        }) { Text("Retry") }
                    }
                }
                needsVideos && (state is ChannelState.NotFound || state is ChannelState.NotMember) -> item(key = "nochannel") {
                    Text("The video channel is not available.", color = look.textSecondary, fontSize = 14.sp)
                }
                needsVideos && (ready == null || !ready.endReached) -> item(key = "more") {
                    Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text(if (ready == null) "Connecting..." else "Searching...", color = look.textSecondary, fontSize = 13.sp)
                    }
                }
                typing && groups.isEmpty() && videos.isEmpty() -> item(key = "none") {
                    Text("No results", color = look.textSecondary, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun SearchPoster(group: SeriesGroup, words: List<String>, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalAppLook.current
    val cover = rememberCover(group)
    Column(modifier = modifier.pressableTile(onClick = onClick)) {
        PosterImage(
            miniThumbnail = cover.mini,
            fileId = cover.fileId,
            modifier = Modifier.fillMaxWidth().aspectRatio(104f / 146f),
            targetPx = 400,
            corner = look.scaled(14.dp)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            highlighted(group.title, words, look.accent),
            color = look.text,
            fontSize = 12.sp,
            maxLines = nameLines(2),
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun VideoRow(item: MediaItem, overrideTitle: String?, overrideThumb: Int, words: List<String>, onClick: () -> Unit) {
    val title = overrideTitle?.takeIf { it.isNotBlank() } ?: item.caption
    val look = LocalAppLook.current
    Box(modifier = Modifier.fillMaxWidth().glassPressable(look.radius, TouchKind.Card, onClick = onClick)) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ThumbnailImage(
                miniThumbnail = if (overrideThumb != 0) null else item.miniThumbnail,
                thumbnailFileId = if (overrideThumb != 0) overrideThumb else item.thumbnailFileId
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    highlighted(title.ifBlank { "Video" }, words, look.accent),
                    color = look.text,
                    maxLines = nameLines(2),
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    formatDuration(item.durationSec),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

private fun formatDuration(sec: Int): String {
    val m = sec / 60
    val s = sec % 60
    return String.format("%d:%02d", m, s)
}
