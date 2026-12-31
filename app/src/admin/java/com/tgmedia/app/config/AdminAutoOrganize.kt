package com.tgmedia.app.config

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.tgmedia.app.series.CaptionParser
import com.tgmedia.app.series.EpisodeBadge
import com.tgmedia.app.series.GroupKind
import com.tgmedia.app.series.ParsedCaption
import com.tgmedia.app.series.QualityStore
import com.tgmedia.app.series.QualityVariant
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

private const val GAP_MS = 1200L
private const val BADGES_PER_MESSAGE = 100
private const val QUALITIES_PER_MESSAGE = 20
private const val DEFAULT_MAIN = 720

private class Video(val id: Long, val caption: String, val height: Int, val parsed: ParsedCaption?)

private class Plan(
    val qualities: List<Pair<Long, List<QualityVariant>>>,
    val badges: List<Pair<Long, EpisodeBadge>>,
    val groups: List<SeriesGroup>,
    val summary: String,
    // Videos whose caption has numbers but no show name, and the names to pick from.
    val nameless: List<Video>,
    val names: List<String>
) {
    val isEmpty get() = qualities.isEmpty() && badges.isEmpty() && groups.isEmpty()
}

/** Reads every caption of the media channel, shows what would change, then saves it. */
@Composable
internal fun AutoOrganizeDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var plan by remember { mutableStateOf<Plan?>(null) }
    var message by remember { mutableStateOf("Reading saved groups...") }
    var busy by remember { mutableStateOf(true) }
    var attempt by remember { mutableStateOf(0) }
    var videos by remember { mutableStateOf<List<Video>>(emptyList()) }
    // Names picked by hand for videos that have none in the caption.
    var chosen by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var naming by remember { mutableStateOf<Video?>(null) }

    LaunchedEffect(attempt) {
        busy = true
        plan = null
        // Without the saved groups and links, a second copy of everything could be made.
        val loaded = suspendCoroutine<Boolean> { next -> SeriesRepository.refresh { next.resume(it) } }
        if (!loaded) {
            message = "Could not read the config channel. Check your connection."
            busy = false
            return@LaunchedEffect
        }
        val found = loadAllVideos { message = "Reading videos... " + it }
        if (found == null) {
            message = "Could not read all videos. Wait a little, then try again."
        } else {
            videos = found
            val made = makePlan(found, chosen)
            plan = made
            message = made.summary
        }
        busy = false
    }

    fun save(p: Plan) {
        busy = true
        scope.launch {
            val problem = apply(p) { message = it }
            SeriesAdmin.refreshLater()
            plan = null
            message = if (problem == null) "All saved." else "Stopped: " + problem + " Wait a little, then tap Retry."
            busy = false
        }
    }

    val target = naming
    val current = plan
    if (target != null && current != null) {
        NameDialog(describe(target), current.names, onPick = { name ->
            chosen = chosen + (target.id to name)
            val made = makePlan(videos, chosen)
            plan = made
            message = made.summary
            naming = null
        }, onDismiss = { naming = null })
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Auto organize") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(message, style = MaterialTheme.typography.bodySmall)
                plan?.nameless?.take(50)?.forEach { v ->
                    TextButton(onClick = { naming = v }, enabled = !busy) {
                        Text("Choose name: " + describe(v))
                    }
                }
            }
        },
        confirmButton = {
            val p = plan
            if (p != null && !p.isEmpty) {
                TextButton(onClick = { save(p) }, enabled = !busy) { Text("Confirm") }
            } else {
                TextButton(onClick = { attempt++ }, enabled = !busy) { Text("Retry") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Close") } }
    )
}

/** "S3 E11 480p FanDub" */
private fun describe(v: Video): String {
    val p = v.parsed ?: return "Video"
    val number = if (p.episode != null) "S" + p.season + " E" + p.episode else "Movie"
    return number + " " + (p.quality ?: v.height) + "p" + (if (p.isFanDub) " FanDub" else "")
}

@Composable
private fun NameDialog(title: String, names: List<String>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = typed, onValueChange = { typed = it }, label = { Text("Show name") })
                names.forEach { n -> TextButton(onClick = { onPick(n) }) { Text(n) } }
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(typed.trim()) }, enabled = typed.isNotBlank()) { Text("Use name") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Null when a page could not be read, so that a half list is never used. */
private suspend fun loadAllVideos(onCount: (Int) -> Unit): List<Video>? {
    val chatId = ChannelRepository.currentChatId()
    if (chatId == 0L) return null
    val out = ArrayList<Video>()
    var from = 0L
    while (true) {
        val query = TdApi.SearchChatMessages(
            chatId, null, "", null, from, 0, 100, TdApi.SearchMessagesFilterPhotoAndVideo()
        )
        val result = suspendCoroutine<TdApi.FoundChatMessages?> { next ->
            TelegramAuth.request(query) { r -> next.resume(r as? TdApi.FoundChatMessages) }
        } ?: return null
        for (m in result.messages) {
            val content = m.content as? TdApi.MessageVideo ?: continue
            val caption = content.caption?.text ?: ""
            val video = content.video ?: continue
            out.add(Video(m.id, caption, sideOf(video.width, video.height), CaptionParser.parse(caption)))
        }
        onCount(out.size)
        from = result.nextFromMessageId
        if (from == 0L || result.messages.isEmpty()) return out
        delay(200)
    }
}

/** The usual name of a video size, used when the caption does not say. */
private fun sideOf(width: Int, height: Int): Int {
    val short = minOf(width, height)
    val long = maxOf(width, height)
    val tiers = listOf(2160 to 3840, 1440 to 2560, 1080 to 1920, 720 to 1280, 480 to 854, 360 to 640, 240 to 426, 144 to 256)
    return tiers.firstOrNull { (s, l) -> short >= s * 0.92 || long >= l * 0.92 }?.first ?: short
}

private const val MOVIE_SUFFIX = " (Movie)"

/** The same show written a little differently must give the same key. */
private fun nameKey(name: String): String =
    name.lowercase().replace('\u2019', '\'').replace(Regex("\\s+"), " ").trim()

/** One group: a show, as fan dub or not, as movie or not. */
private data class ShowKey(val name: String, val fanDub: Boolean, val movie: Boolean) {
    val kind: String get() = if (fanDub) GroupKind.FANDUB else if (movie) GroupKind.MOVIE else GroupKind.SERIES
}

private data class EpisodeKey(val show: ShowKey, val season: Int?, val episode: Int?)

private fun makePlan(videos: List<Video>, chosen: Map<Long, String>): Plan {
    val oldSets = QualityStore.sets
    val oldBadges = SeriesRepository.badges.value
    val saved = SeriesRepository.series.value
    val newSets = ArrayList<Pair<Long, List<QualityVariant>>>()
    val newBadges = ArrayList<Pair<Long, EpisodeBadge>>()
    val mainOf = HashMap<Long, Long>()
    val numbers = HashMap<Long, EpisodeBadge>()
    val shows = LinkedHashMap<ShowKey, ArrayList<Long>>()
    val names = HashMap<ShowKey, String>()
    val nameless = ArrayList<Video>()
    var duplicates = 0

    // A video without a name that is already in a group keeps that group's name.
    fun showName(v: Video): String {
        val main = QualityStore.mainOf(v.id)
        return chosen[v.id]
            ?: v.parsed!!.show.ifEmpty { saved.firstOrNull { main in it.episodeIds }?.title?.removeSuffix(MOVIE_SUFFIX) ?: "" }
    }

    val byEpisode = LinkedHashMap<EpisodeKey, ArrayList<Video>>()
    // Oldest first, so the first upload of a quality is the one that is kept.
    for (v in videos.filter { it.parsed != null }.sortedBy { it.id }) {
        val p = v.parsed!!
        val name = showName(v)
        if (name.isBlank()) {
            nameless.add(v)
            continue
        }
        val show = ShowKey(nameKey(name), p.isFanDub, p.isMovie)
        names.getOrPut(show) { name }
        byEpisode.getOrPut(EpisodeKey(show, p.season, p.episode)) { ArrayList() }.add(v)
    }

    for ((key, posts) in byEpisode) {
        // A set that already exists keeps its main video and its names.
        val existing = posts.map { QualityStore.mainOf(it.id) }.firstOrNull { oldSets.containsKey(it) }
        val old = existing?.let { oldSets[it] }.orEmpty()
        val list = ArrayList(old)
        var main = existing
        val fresh = posts.filter { post -> old.none { it.messageId == post.id } }
        val wanted = fresh.sortedBy { if ((it.parsed!!.quality ?: it.height) == DEFAULT_MAIN) 0 else 1 }
        for (post in wanted) {
            val q = post.parsed!!.quality ?: post.height
            if (list.any { it.height == q }) {
                duplicates++
                continue
            }
            list.add(QualityVariant(post.id, q.toString() + "p", q))
        }
        if (main == null) {
            main = (list.firstOrNull { it.height == DEFAULT_MAIN } ?: list.maxByOrNull { it.height })?.messageId
                ?: continue
        }
        if (list.size > 1 && list.size != old.size) newSets.add(main to list)
        list.forEach { mainOf[it.messageId] = main }

        if (key.episode != null) {
            val absolute = posts.firstNotNullOfOrNull { it.parsed!!.absolute }
            val badge = EpisodeBadge(key.season, key.episode, absolute)
            numbers[main] = badge
            if (oldBadges[main] != badge) newBadges.add(main to badge)
        }
        shows.getOrPut(key.show) { ArrayList() }.add(main)
    }

    val groups = ArrayList<SeriesGroup>()
    val lines = ArrayList<String>()
    var stamp = System.currentTimeMillis()
    for ((key, mains) in shows) {
        // A fan dub movie and a fan dub series share one section, so the movie says so in its name.
        val suffix = if (key.movie && key.fanDub) MOVIE_SUFFIX else ""
        val name = names.getValue(key) + suffix
        val old = saved.firstOrNull { nameKey(it.title) == nameKey(name) && it.kind == key.kind }
        val before = old?.episodeIds.orEmpty()
        val all = (before.map { mainOf[it] ?: it } + mains).distinct()
        val sorted = all.sortedWith(
            compareBy<Long>(
                { (numbers[it] ?: oldBadges[it])?.season ?: Int.MAX_VALUE },
                { (numbers[it] ?: oldBadges[it])?.episode ?: Int.MAX_VALUE }
            )
        )
        if (old != null && sorted == before) continue
        val sid = old?.id ?: java.lang.Long.toString(stamp++, 36)
        groups.add(SeriesGroup(sid, old?.title ?: name, old?.coverFileId ?: 0, sorted, key.kind))
        val label = when (key.kind) {
            GroupKind.FANDUB -> "FanDub"
            GroupKind.MOVIE -> "Movie"
            else -> "Series"
        }
        lines.add((if (old == null) "NEW " else "UPDATE ") + label + ": " + name + " (" + sorted.size + ")")
    }

    val unread = videos.filter { it.parsed == null }
    val summary = StringBuilder()
    summary.append("Videos: ").append(videos.size)
    summary.append("\nGroups to save: ").append(groups.size)
    lines.forEach { summary.append("\n").append(it) }
    summary.append("\nQuality links: ").append(newSets.size)
    summary.append("\nEpisode labels: ").append(newBadges.size)
    if (duplicates > 0) summary.append("\nSame quality twice (skipped): ").append(duplicates)
    if (unread.isNotEmpty()) {
        summary.append("\nCaption not understood: ").append(unread.size)
        unread.take(10).forEach {
            summary.append("\n  - ").append(it.caption.replace('\n', ' ').take(60).ifBlank { "(no caption)" })
        }
    }
    if (nameless.isNotEmpty()) summary.append("\nNo name in caption: ").append(nameless.size)
    if (groups.isEmpty() && newSets.isEmpty() && newBadges.isEmpty()) summary.append("\nNothing new to save.")
    val known = (saved.map { it.title.removeSuffix(MOVIE_SUFFIX) } + names.values).distinctBy { nameKey(it) }.sorted()
    return Plan(newSets, newBadges, groups, summary.toString(), nameless, known)
}

/** Sends links, then labels, then groups. Returns the problem, or null when all was saved. */
private suspend fun apply(plan: Plan, onStep: (String) -> Unit): String? {
    val sets = plan.qualities.chunked(QUALITIES_PER_MESSAGE)
    for ((i, chunk) in sets.withIndex()) {
        onStep("Saving qualities " + (i + 1) + " of " + sets.size + "...")
        val list = JSONArray()
        for ((main, variants) in chunk) {
            val v = JSONArray()
            variants.forEach { v.put(JSONObject().put("id", it.messageId).put("q", it.label).put("h", it.height)) }
            list.put(JSONObject().put("id", main).put("v", v))
        }
        val problem = send(JSONObject().put("type", "qualities").put("list", list))
        if (problem != null) return problem
        chunk.forEach { (main, variants) -> QualityStore.put(main, variants) }
        delay(GAP_MS)
    }

    val badges = plan.badges.chunked(BADGES_PER_MESSAGE)
    for ((i, chunk) in badges.withIndex()) {
        onStep("Saving labels " + (i + 1) + " of " + badges.size + "...")
        val list = JSONArray()
        for ((id, b) in chunk) {
            list.put(JSONArray().put(id).put(b.season ?: 0).put(b.episode ?: 0).put(b.absolute ?: 0))
        }
        val problem = send(JSONObject().put("type", "badges").put("list", list))
        if (problem != null) return problem
        chunk.forEach { (id, b) -> SeriesRepository.setBadgeLocal(id, b) }
        delay(GAP_MS)
    }

    for ((i, g) in plan.groups.withIndex()) {
        onStep("Saving group " + (i + 1) + " of " + plan.groups.size + "...")
        val problem = suspendCoroutine<String?> { next ->
            SeriesAdmin.save(g.id, g.title, g.kind, g.episodeIds, null) { ok, err ->
                next.resume(if (ok) null else err ?: "Failed to save.")
            }
        }
        if (problem != null) return problem
        SeriesRepository.upsertLocal(g)
        delay(GAP_MS)
    }
    return null
}

private suspend fun send(json: JSONObject): String? = suspendCoroutine { next ->
    SeriesAdmin.sendText(json.toString()) { ok, err ->
        next.resume(if (ok) null else err ?: "Failed to save.")
    }
}
