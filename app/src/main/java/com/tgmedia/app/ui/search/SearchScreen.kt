package com.tgmedia.app.ui.search

import com.tgmedia.app.ui.components.glassGloss
import com.tgmedia.app.ui.components.glassChip
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.draw.rotate
import androidx.activity.compose.BackHandler
import org.json.JSONArray
import com.tgmedia.app.ui.home.rememberCover
import com.tgmedia.app.ui.components.pressableTile
import com.tgmedia.app.ui.components.PosterImage
import com.tgmedia.app.series.SeriesGroup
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
import androidx.compose.material3.Icon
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
import com.tgmedia.app.ui.components.GlassIconButton
import com.tgmedia.app.ui.components.glassSurface
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.ui.theme.LocalAppLook


private val FILTERS = listOf("All", "Series", "Movies", "FanDub")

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

/**
 * Search for groups only. Typing shows matching names; Enter or a name opens the results page
 * with its filters, and the arrow puts a name in the search bar to narrow further.
 */
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onOpenSeries: (String) -> Unit,
    modifier: Modifier = Modifier,
    // False while the full player is on top, so Back belongs to the player.
    backEnabled: Boolean = true
) {
    val look = LocalAppLook.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val series by SeriesRepository.series.collectAsState()
    var field by remember { mutableStateOf(TextFieldValue("")) }
    // The searched text while the results page is open, otherwise null.
    var submitted by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("All") }
    var history by remember { mutableStateOf(SearchHistory.read(context)) }
    val focus = remember { FocusRequester() }

    fun saveSearch(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        history = (listOf(t) + history.filter { !it.equals(t, ignoreCase = true) }).take(8)
        SearchHistory.write(context, history)
    }

    fun put(text: String) {
        field = TextFieldValue(text, TextRange(text.length))
    }

    fun search(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        put(t)
        saveSearch(t)
        focusManager.clearFocus()
        filter = "All"
        submitted = t
    }

    BackHandler(enabled = backEnabled && submitted != null) { submitted = null }

    val done = submitted
    val words = (done ?: field.text).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassIconButton(onClick = { if (done != null) submitted = null else onBack() }, size = 48.dp) {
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
                    if (done != null) {
                        // A tap goes back to editing the text.
                        Text(
                            done,
                            color = look.text,
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().clickable { submitted = null }
                        )
                    } else {
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        if (field.text.isEmpty()) {
                            Text("Search", color = look.textSecondary, fontSize = 16.sp)
                        }
                        BasicTextField(
                            value = field,
                            onValueChange = { field = it },
                            singleLine = true,
                            textStyle = TextStyle(color = look.text, fontSize = 16.sp),
                            cursorBrush = SolidColor(look.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { search(field.text) }),
                            modifier = Modifier.fillMaxWidth().focusRequester(focus)
                        )
                    }
                }
                if (field.text.isNotEmpty()) {
                    Box(
                        modifier = Modifier.clickable {
                            put("")
                            submitted = null
                        }.padding(8.dp)
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear", tint = look.text)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        if (done != null) {
            // Results page.
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp)) {
                FILTERS.forEach { name ->
                    val on = name == filter
                    Box(
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .then(
                                if (on) Modifier.background(look.accent, RoundedCornerShape(999.dp)).glassGloss(999.dp)
                                else Modifier.glassChip(999.dp, look.text.copy(alpha = 0.08f))
                            )
                            .clickable { filter = name }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(name, color = if (on) look.onAccent else look.text, fontSize = 13.sp)
                    }
                }
            }
            val kind = when (filter) {
                "Series" -> GroupKind.SERIES
                "Movies" -> GroupKind.MOVIE
                "FanDub" -> GroupKind.FANDUB
                else -> null
            }
            val results = series.filter { (kind == null || it.kind == kind) && matches(it.title, words) }
            if (results.isEmpty()) {
                Text("No results", color = look.textSecondary, fontSize = 14.sp)
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().rubberBand(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(results.chunked(3), key = { "g_" + it.first().id }) { row ->
                        PosterLine(row, words) { onOpenSeries(it) }
                    }
                }
            }
        } else if (words.isNotEmpty()) {
            // Suggestions: names that start with the typed text come first.
            val typed = field.text.trim()
            val names = series.map { it.title }.distinct()
                .filter { matches(it, words) }
                .sortedBy { if (it.startsWith(typed, ignoreCase = true)) 0 else 1 }
                .take(10)
            LazyColumn(modifier = Modifier.fillMaxSize().rubberBand()) {
                items(names, key = { "s_" + it }) { name ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { search(name) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = null, tint = look.textSecondary)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            highlighted(name, words, look.accent),
                            color = look.text,
                            fontSize = 15.sp,
                            maxLines = nameLines(2),
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(vertical = 14.dp)
                        )
                        Box(
                            modifier = Modifier.clickable {
                                put(name)
                                focus.requestFocus()
                            }.padding(12.dp)
                        ) {
                            // The back arrow turned to point up and left, towards the search bar.
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Put in search bar",
                                tint = look.textSecondary,
                                modifier = Modifier.rotate(45f)
                            )
                        }
                    }
                }
                if (names.isEmpty()) {
                    item(key = "none") { Text("No results", color = look.textSecondary, fontSize = 14.sp) }
                }
            }
        } else {
            // Empty search bar: recent searches, then new groups.
            LazyColumn(
                modifier = Modifier.fillMaxSize().rubberBand(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (history.isNotEmpty()) {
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
                            modifier = Modifier.fillMaxWidth().clickable { put(old) }.padding(vertical = 8.dp)
                        )
                    }
                }
                if (series.isNotEmpty()) {
                    item(key = "newTitle") {
                        Text("New", color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    items(series.take(9).chunked(3), key = { "n_" + it.first().id }) { row ->
                        PosterLine(row, words) { onOpenSeries(it) }
                    }
                }
            }
        }
    }
}

/** One line of the three column poster grid. */
@Composable
private fun PosterLine(row: List<SeriesGroup>, words: List<String>, onClick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        row.forEach { g -> SearchPoster(g, words, Modifier.weight(1f)) { onClick(g.id) } }
        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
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
