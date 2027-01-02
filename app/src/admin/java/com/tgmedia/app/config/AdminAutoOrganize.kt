package com.tgmedia.app.config

import com.tgmedia.app.series.CaptionParser
import com.tgmedia.app.series.GroupKind
import com.tgmedia.app.series.ParsedCaption
import com.tgmedia.app.series.QualityStore
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.delay
import org.drinkless.tdlib.TdApi
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

private const val DEFAULT_MAIN = 720
private const val MOVIE_SUFFIX = " (Movie)"

internal class Video(val id: Long, val caption: String, val height: Int, val parsed: ParsedCaption?)

/** Null when a page could not be read, so that a half list is never used. */
internal suspend fun loadAllVideos(onCount: (Int) -> Unit): List<Video>? {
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

private val SMALL_WORDS = setOf("a", "an", "the", "i", "my")

/** The words that tell shows apart: no capitals, marks or small words. */
private fun wordsOf(name: String): List<String> =
    CaptionParser.tidy(name).lowercase()
        .replace("&", " and ").replace(Regex("['\u2019]"), "")
        .split(Regex("[^\\p{L}\\p{M}\\p{N}]+"))
        .filter { it.isNotEmpty() && it !in SMALL_WORDS }

private fun distance(a: String, b: String): Int {
    var row = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val next = IntArray(b.length + 1)
        next[0] = i
        for (j in 1..b.length) {
            next[j] = minOf(next[j - 1] + 1, row[j] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        row = next
    }
    return row[b.length]
}

/**
 * The same show, allowing one longer word to be spelled a little wrong. Different numbers
 * (sequels) never match.
 */
private fun sameShow(x: String, y: String): Boolean {
    val a = wordsOf(x)
    val b = wordsOf(y)
    if (a.isEmpty() || b.isEmpty()) return x.trim().equals(y.trim(), ignoreCase = true)
    if (a.joinToString("") == b.joinToString("")) return true
    if (a.size != b.size || a.size < 2) return false
    val different = a.indices.filter { a[it] != b[it] }
    if (different.size != 1) return false
    val p = a[different[0]]
    val q = b[different[0]]
    if (p.any { it.isDigit() } || q.any { it.isDigit() }) return false
    val shortest = minOf(p.length, q.length)
    // "year" and "years", or "takagi" and "tagaki".
    return (shortest >= 4 && (p == q + "s" || q == p + "s")) || (shortest >= 5 && distance(p, q) <= 2)
}

/** The same episode found in two joined groups becomes one episode with both qualities. */
private fun joinEpisodes(start: Draft, sid: String): Draft {
    var draft = start
    val numbered = draft.group(sid)!!.episodes.filter { it.episode != null }.groupBy { it.season to it.episode }
    for (same in numbered.values.filter { it.size > 1 }) {
        // The one that already has the most qualities takes in the others.
        val keep = same.maxByOrNull { it.qualities.size }!!
        for (other in same.filter { it.main != keep.main }) {
            val kept = draft.group(sid)!!.episodes.first { it.main == keep.main }
            // Every video of it is already a quality of the kept episode.
            if (other.qualities.all { q -> kept.qualities.any { it.id == q.id } }) {
                draft = draft.removeEpisode(sid, other.main)
                continue
            }
            val have = kept.qualities.map { it.height }
            if (other.qualities.any { it.height in have }) continue
            for (q in other.qualities) draft = draft.moveQuality(sid, other.main, q.id, sid, keep.main)
        }
    }
    return draft
}

/** Groups of one show that were saved or made under two spellings are shown as one. */
private fun joinGroups(start: Draft, same: (String, String) -> Boolean): Draft {
    var draft = start
    // The group with a cover stays, then one not named in all capitals, then the biggest.
    val order = start.groups.sortedWith(
        compareBy<DraftGroup>({ it.coverFileId == 0 }, { g -> g.name.none { it.isLowerCase() } }, { -it.episodes.size })
    )
    for (target in order) {
        if (draft.group(target.sid) == null) continue
        val others = draft.groups.filter { it.sid != target.sid && it.kind == target.kind && same(it.name, target.name) }
        for (other in others) draft = draft.merge(other.sid, target.sid)
        if (others.isNotEmpty()) draft = joinEpisodes(draft, target.sid)
        val g = draft.group(target.sid)!!
        val clean = CaptionParser.tidy(g.name)
        if (clean.isNotEmpty() && clean != g.name) draft = draft.change(g.sid) { it.copy(name = clean) }
    }
    return draft
}

private data class EpisodeKey(
    val name: String, val fanDub: Boolean, val movie: Boolean, val season: Int?, val episode: Int?
) {
    val kind: String get() = if (fanDub) GroupKind.FANDUB else if (movie) GroupKind.MOVIE else GroupKind.SERIES
}

private fun infoOf(v: Video?, id: Long): String {
    val p = v?.parsed
    if (p == null) return v?.caption?.replace('\n', ' ')?.take(40)?.ifBlank { null } ?: ("Video " + id)
    val number = if (p.episode != null) "S" + p.season + " E" + p.episode else ""
    return listOf(p.show, number).filter { it.isNotEmpty() }.joinToString(" ")
}

private fun qualityOf(v: Video): DraftQuality {
    val q = v.parsed?.quality ?: v.height
    return DraftQuality(v.id, q.toString() + "p", q)
}

/**
 * Saved groups plus what the captions add to them. A video that is already in a group stays
 * there, and a video without a show name is never added.
 */
internal fun buildDraft(videos: List<Video>, aliases: Map<String, String> = emptyMap()): Draft {
    // [aliases] are names the AI found to be the same show.
    fun target(name: String): String = aliases[name] ?: name
    fun same(a: String, b: String): Boolean = sameShow(target(a), target(b))
    val byId = videos.associateBy { it.id }
    val sets = QualityStore.sets
    val badges = SeriesRepository.badges.value

    fun episodeOf(main: Long): DraftEpisode {
        val badge = badges[main]
        val list = sets[main]?.map { DraftQuality(it.messageId, it.label, it.height) }
            ?: listOf(byId[main]?.let { qualityOf(it) } ?: DraftQuality(main, "Video", 0))
        return DraftEpisode(main, badge?.season, badge?.episode, badge?.absolute, list, infoOf(byId[main], main))
    }

    val groups = SeriesRepository.series.value.map { g ->
        DraftGroup(
            g.id, g.title, g.kind, g.episodeIds.map { episodeOf(it) }, isNew = false, dirty = false,
            coverFileId = g.coverFileId, baseName = g.title, baseEpisodes = g.episodeIds
        )
    }.toMutableList()

    // One spelling for each show: a saved group's, else the most used one not in all capitals.
    val spelling = HashMap<String, String>()
    val used = videos.mapNotNull { v -> v.parsed?.show?.takeIf { it.isNotEmpty() } }.groupingBy { it }.eachCount()
    val chosen = ArrayList<String>(groups.map { it.name.removeSuffix(MOVIE_SUFFIX) })
    val best = used.keys.sortedWith(
        compareBy<String>({ name -> name.none { it.isLowerCase() } }, { -used.getValue(it) })
    )
    for (name in best) {
        val found = chosen.firstOrNull { same(it, name) }
        if (found == null) chosen.add(name)
        spelling[name] = found ?: name
    }

    val byEpisode = LinkedHashMap<EpisodeKey, ArrayList<Video>>()
    var nameless = 0
    var duplicates = 0
    for (v in videos.filter { it.parsed != null }.sortedBy { it.id }) {
        val p = v.parsed!!
        if (p.show.isEmpty()) {
            val main = QualityStore.mainOf(v.id)
            if (groups.none { g -> g.episodes.any { it.main == main } }) nameless++
            continue
        }
        val key = EpisodeKey(spelling.getValue(p.show), p.isFanDub, p.isMovie, p.season, p.episode)
        byEpisode.getOrPut(key) { ArrayList() }.add(v)
    }

    var stamp = System.currentTimeMillis()
    for ((key, posts) in byEpisode) {
        val existing = posts.map { QualityStore.mainOf(it.id) }.firstOrNull { sets.containsKey(it) }
        val grouped = existing ?: posts.firstOrNull { p -> groups.any { g -> g.episodes.any { it.main == p.id } } }?.id
        val old = (existing?.let { sets[it] }.orEmpty()).map { DraftQuality(it.messageId, it.label, it.height) }
        val list = ArrayList(old)
        if (list.isEmpty() && grouped != null) byId[grouped]?.let { list.add(qualityOf(it)) }
        val fresh = posts.filter { post ->
            list.none { it.id == post.id } && (QualityStore.mainOf(post.id) == post.id) && !sets.containsKey(post.id)
        }
        // Of two with the same quality, the one with more than one audio wins, then the newest.
        val ranked = fresh.sortedWith(compareBy<Video>({ it.parsed?.multiAudio != true }, { -it.id }))
        for (post in ranked.sortedBy { if (qualityOf(it).height == DEFAULT_MAIN) 0 else 1 }) {
            val q = qualityOf(post)
            if (list.any { it.height == q.height }) duplicates++ else list.add(q)
        }
        val main = grouped
            ?: (list.firstOrNull { it.height == DEFAULT_MAIN } ?: list.maxByOrNull { it.height })?.id
            ?: continue

        val p = posts.first().parsed!!
        val suffix = if (key.movie && key.fanDub) MOVIE_SUFFIX else ""
        var index = groups.indexOfFirst { g -> g.episodes.any { it.main == main } }
        if (index < 0) index = groups.indexOfFirst { same(it.name, key.name + suffix) && it.kind == key.kind }
        if (index < 0) {
            val sid = java.lang.Long.toString(stamp++, 36)
            groups.add(DraftGroup(sid, key.name + suffix, key.kind, emptyList(), isNew = true, dirty = true))
            index = groups.lastIndex
        }
        val group = groups[index]
        val before = group.episodes.firstOrNull { it.main == main }
        var ep = before ?: DraftEpisode(main, null, null, null, emptyList(), infoOf(byId[main], main))
        ep = ep.copy(qualities = list)
        // Numbers already saved, perhaps fixed by hand, are kept.
        val badge = badges[main]
        ep = if (badge != null) {
            ep.copy(season = badge.season, episode = badge.episode, absolute = badge.absolute)
        } else {
            ep.copy(season = key.season, episode = key.episode, absolute = posts.firstNotNullOfOrNull { it.parsed!!.absolute })
        }
        val inList = list.map { it.id }.toSet()
        val others = group.episodes.filter { it.main != main && it.main !in inList }
        val changed = before == null || before.qualities.map { it.id }.toSet() != inList ||
            before.badge != ep.badge || others.size != group.episodes.size - 1
        if (changed) {
            groups[index] = group.copy(episodes = sortEpisodes(others + ep), dirty = true)
        }
    }

    val unread = videos.filter { it.parsed == null }
    val report = StringBuilder("Videos: " + videos.size)
    if (nameless > 0) report.append("\nNo name: ").append(nameless).append(" (add manually)")
    if (duplicates > 0) report.append("\nSame quality twice (skipped): ").append(duplicates)
    if (unread.isNotEmpty()) {
        report.append("\nCaption not understood: ").append(unread.size)
        unread.take(5).forEach {
            report.append("\n  - ").append(it.caption.replace('\n', ' ').take(60).ifBlank { "(no caption)" })
        }
    }
    return joinGroups(Draft(groups, report.toString()), ::same)
}
