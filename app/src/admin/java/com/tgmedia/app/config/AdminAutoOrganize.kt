package com.tgmedia.app.config

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
    val summary: String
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
        val videos = loadAllVideos { message = "Reading videos... " + it }
        if (videos == null) {
            message = "Could not read all videos. Wait a little, then try again."
        } else {
            val made = makePlan(videos)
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

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Auto organize") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(message, style = MaterialTheme.typography.bodySmall)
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

private fun makePlan(videos: List<Video>): Plan {
    val oldSets = QualityStore.sets
    val oldBadges = SeriesRepository.badges.value
    val newSets = ArrayList<Pair<Long, List<QualityVariant>>>()
    val newBadges = ArrayList<Pair<Long, EpisodeBadge>>()
    val mainOf = HashMap<Long, Long>()
    val numbers = HashMap<Long, EpisodeBadge>()
    val shows = LinkedHashMap<String, ArrayList<Long>>()
    val names = HashMap<String, String>()
    var duplicates = 0

    // Oldest first, so the first upload of a quality is the one that is kept.
    val byEpisode = videos.filter { it.parsed != null }.sortedBy { it.id }.groupBy {
        val p = it.parsed!!
        Triple(p.show.lowercase(), p.season, p.episode)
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

        val p = posts.first().parsed!!
        val absolute = posts.firstNotNullOfOrNull { it.parsed!!.absolute }
        val badge = EpisodeBadge(p.season, p.episode, absolute)
        numbers[main] = badge
        if (oldBadges[main] != badge) newBadges.add(main to badge)
        shows.getOrPut(key.first) { ArrayList() }.add(main)
        names[key.first] = p.show
    }

    val groups = ArrayList<SeriesGroup>()
    val lines = ArrayList<String>()
    val saved = SeriesRepository.series.value
    var stamp = System.currentTimeMillis()
    for ((key, mains) in shows) {
        val name = names.getValue(key)
        val old = saved.firstOrNull { it.title.trim().lowercase() == key }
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
        groups.add(SeriesGroup(sid, old?.title ?: name, old?.coverFileId ?: 0, sorted, old?.kind ?: GroupKind.SERIES))
        val seasons = sorted.mapNotNull { (numbers[it] ?: oldBadges[it])?.season }.distinct().sorted()
        lines.add(
            (if (old == null) "NEW: " else "UPDATE: ") + name + "\n  " + sorted.size + " episodes, season " +
                seasons.joinToString()
        )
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
        unread.take(10).forEach { summary.append("\n  - ").append(it.caption.take(60).ifBlank { "(no caption)" }) }
    }
    if (groups.isEmpty() && newSets.isEmpty() && newBadges.isEmpty()) summary.append("\nNothing new to save.")
    return Plan(newSets, newBadges, groups, summary.toString())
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
