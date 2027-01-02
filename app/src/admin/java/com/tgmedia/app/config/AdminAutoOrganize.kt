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
import kotlin.math.abs
import kotlin.math.ln

private const val DEFAULT_MAIN = 720
private const val MOVIE_SUFFIX = " (Movie)"

internal class Video(
    val id: Long,
    val caption: String,
    val height: Int,
    val parsed: ParsedCaption?,
    val size: Long = 0L,
    val fileName: String = ""
) {
    /** The text shown when the numbers could not be read. */
    val title: String get() = caption.replace('\n', ' ').ifBlank { fileName }.ifBlank { "(no name)" }.take(60)
}

/** Reads the caption first. What it does not say is taken from the file name. */
private fun read(caption: String, fileName: String): ParsedCaption? {
    val text = CaptionParser.parse(caption)
    val file = CaptionParser.parse(fileName.substringBeforeLast('.').replace('_', ' '))
    if (text == null) return file
    if (file == null) return text
    return text.copy(show = text.show.ifEmpty { file.show }, quality = text.quality ?: file.quality)
}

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
            val file = video.video
            val size = file.size.toLong().takeIf { it > 0 } ?: file.expectedSize.toLong()
            val name = video.fileName ?: ""
            out.add(Video(m.id, caption, sideOf(video.width, video.height), read(caption, name), size, name))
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

private val LADDER = listOf(480, 720, 1080, 2160)
private val EXTRA_TIERS = listOf(360, 1440, 240, 144)

/**
 * Adds [posts] to one episode's [list] and returns the duplicates. A quality written in the
 * caption or file name is kept. The others get the free qualities in the order of file size,
 * as close to the real resolution as possible, so that no quality appears twice.
 */
internal fun addQualities(list: ArrayList<DraftQuality>, posts: List<Video>, sizes: Map<Long, Long>): List<Long> {
    val duplicates = ArrayList<Long>()
    // Of two alike, the one with more than one audio wins, then the newest.
    val ranked = posts.sortedWith(compareBy<Video>({ it.parsed?.multiAudio != true }, { -it.id }))
    for (post in ranked.filter { it.parsed?.quality != null }) {
        val q = qualityOf(post)
        if (list.any { it.height == q.height }) duplicates.add(post.id) else list.add(q)
    }
    val seen = list.mapNotNull { sizes[it.id] }.filter { it > 0 }.toHashSet()
    val unknown = ArrayList<Video>()
    for (post in ranked.filter { it.parsed?.quality == null }) {
        if (post.size > 0 && !seen.add(post.size)) duplicates.add(post.id) else unknown.add(post)
    }
    if (unknown.isEmpty()) return duplicates
    unknown.sortBy { it.size }

    val taken = list.map { it.height }.toHashSet()
    val tiers = ArrayList(LADDER)
    for (extra in EXTRA_TIERS) {
        if (tiers.count { it !in taken } >= unknown.size && tiers.size >= list.size + unknown.size) break
        tiers.add(extra)
    }
    val free = tiers.filter { it !in taken }.sorted()
    val anchors = list.mapNotNull { q -> sizes[q.id]?.let { it to q.height } }

    fun cost(v: Video, tier: Int): Double {
        val wrongOrder = anchors.count { (size, height) ->
            (v.size < size && tier > height) || (v.size > size && tier < height)
        }
        return wrongOrder * 100 + abs(ln(tier.toDouble() / v.height.coerceAtLeast(1)))
    }

    val count = minOf(unknown.size, free.size)
    var best = emptyList<Int>()
    var bestCost = Double.MAX_VALUE
    fun pick(from: Int, chosen: List<Int>, total: Double) {
        if (chosen.size == count) {
            if (total < bestCost) {
                bestCost = total
                best = chosen
            }
            return
        }
        for (i in from..free.size - (count - chosen.size)) {
            pick(i + 1, chosen + free[i], total + cost(unknown[chosen.size], free[i]))
        }
    }
    pick(0, emptyList(), 0.0)
    best.forEachIndexed { i, tier -> list.add(DraftQuality(unknown[i].id, tier.toString() + "p", tier)) }
    return duplicates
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

/** Puts the episode in its place. An order arranged by hand is not sorted again. */
internal fun addEpisode(list: List<DraftEpisode>, ep: DraftEpisode): List<DraftEpisode> = when {
    list.any { it.main == ep.main } -> list.map { if (it.main == ep.main) ep else it }
    list == sortEpisodes(list) -> sortEpisodes(list + ep)
    else -> list + ep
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

internal fun qualityOf(v: Video): DraftQuality {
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
    // Only untouched videos: nothing already given a quality, grouped or set aside.
    val done = groups.flatMap { g -> g.episodes.map { it.main } }.toHashSet()
    val hidden = SeriesRepository.hidden.value
    val untouched = videos.filter {
        it.id !in done && it.id !in sets && !QualityStore.isCopy(it.id) && it.id !in hidden
    }
    for (v in untouched.filter { it.parsed != null }) {
        val p = v.parsed!!
        if (p.show.isEmpty()) {
            nameless++
            continue
        }
        val key = EpisodeKey(spelling.getValue(p.show), p.isFanDub, p.isMovie, p.season, p.episode)
        byEpisode.getOrPut(key) { ArrayList() }.add(v)
    }

    var stamp = System.currentTimeMillis()
    val sizes = videos.associate { it.id to it.size }
    for ((key, posts) in byEpisode) {
        val suffix = if (key.movie && key.fanDub) MOVIE_SUFFIX else ""
        var index = groups.indexOfFirst { same(it.name, key.name + suffix) && it.kind == key.kind }
        val before = if (index < 0) null else groups[index].episodes.firstOrNull {
            (key.movie || it.episode != null) && it.season == key.season && it.episode == key.episode
        }
        val list = ArrayList(before?.qualities.orEmpty())
        duplicates += addQualities(list, posts, sizes).size
        if (list.size == before?.qualities?.size) continue
        val main = before?.main
            ?: (list.firstOrNull { it.height == DEFAULT_MAIN } ?: list.maxByOrNull { it.height })?.id
            ?: continue
        if (index < 0) {
            val sid = java.lang.Long.toString(stamp++, 36)
            groups.add(DraftGroup(sid, key.name + suffix, key.kind, emptyList(), isNew = true, dirty = true))
            index = groups.lastIndex
        }
        val group = groups[index]
        val ep = before?.copy(qualities = list) ?: DraftEpisode(
            main, key.season, key.episode, posts.firstNotNullOfOrNull { it.parsed!!.absolute }, list,
            infoOf(byId[main], main)
        )
        groups[index] = group.copy(episodes = addEpisode(group.episodes, ep), dirty = true)
    }

    val unread = videos.filter { it.parsed == null }
    val report = StringBuilder("Videos: " + videos.size)
    if (nameless > 0) report.append("\nNo name: ").append(nameless).append(" (add manually)")
    if (duplicates > 0) report.append("\nSame quality twice (skipped): ").append(duplicates)
    if (unread.isNotEmpty()) {
        report.append("\nCaption not understood: ").append(unread.size)
        unread.take(5).forEach {
            report.append("\n  - ").append(it.title)
        }
    }
    return Draft(groups, report.toString())
}
