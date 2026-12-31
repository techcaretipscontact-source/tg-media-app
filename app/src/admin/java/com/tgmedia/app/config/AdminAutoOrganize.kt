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

/** The same show written a little differently must give the same key. */
private fun nameKey(name: String): String =
    name.lowercase().replace('\u2019', '\'').replace(Regex("\\s+"), " ").trim()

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
internal fun buildDraft(videos: List<Video>): Draft {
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

    val byEpisode = LinkedHashMap<EpisodeKey, ArrayList<Video>>()
    var nameless = 0
    var duplicates = 0
    // Oldest first, so the first upload of a quality is the one that is kept.
    for (v in videos.filter { it.parsed != null }.sortedBy { it.id }) {
        val p = v.parsed!!
        if (p.show.isEmpty()) {
            val main = QualityStore.mainOf(v.id)
            if (groups.none { g -> g.episodes.any { it.main == main } }) nameless++
            continue
        }
        val key = EpisodeKey(nameKey(p.show), p.isFanDub, p.isMovie, p.season, p.episode)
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
        for (post in fresh.sortedBy { if (qualityOf(it).height == DEFAULT_MAIN) 0 else 1 }) {
            val q = qualityOf(post)
            if (list.any { it.height == q.height }) duplicates++ else list.add(q)
        }
        val main = grouped
            ?: (list.firstOrNull { it.height == DEFAULT_MAIN } ?: list.maxByOrNull { it.height })?.id
            ?: continue

        val p = posts.first().parsed!!
        val suffix = if (key.movie && key.fanDub) MOVIE_SUFFIX else ""
        var index = groups.indexOfFirst { g -> g.episodes.any { it.main == main } }
        if (index < 0) index = groups.indexOfFirst { nameKey(it.name) == nameKey(p.show + suffix) && it.kind == key.kind }
        if (index < 0) {
            val sid = java.lang.Long.toString(stamp++, 36)
            groups.add(DraftGroup(sid, p.show + suffix, key.kind, emptyList(), isNew = true, dirty = true))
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
    return Draft(groups, report.toString())
}
