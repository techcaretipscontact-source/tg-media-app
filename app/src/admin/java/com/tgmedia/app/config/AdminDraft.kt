package com.tgmedia.app.config

import com.tgmedia.app.series.EpisodeBadge
import com.tgmedia.app.series.GroupKind
import com.tgmedia.app.series.QualityStore
import com.tgmedia.app.series.QualityVariant
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

private const val GAP_MS = 1200L
private const val BADGES_PER_MESSAGE = 100
private const val QUALITIES_PER_MESSAGE = 20

internal data class DraftQuality(val id: Long, val label: String, val height: Int)

/** One episode of a draft group. The main video is the first quality marked by [main]. */
internal data class DraftEpisode(
    val main: Long,
    val season: Int?,
    val episode: Int?,
    val absolute: Int?,
    val qualities: List<DraftQuality>,
    // The caption in short, to know which video this is.
    val info: String,
    // Null means the title is not being changed.
    val title: String? = null,
    val thumbPath: String? = null,
    val clearThumb: Boolean = false
) {
    val badge: EpisodeBadge? get() = if (season == null && episode == null) null else EpisodeBadge(season, episode, absolute)
    fun name(): String = badge?.label() ?: info
}

internal data class DraftGroup(
    val sid: String,
    val name: String,
    val kind: String,
    val episodes: List<DraftEpisode>,
    val isNew: Boolean,
    // Only a changed group is ever saved.
    val dirty: Boolean,
    val skipped: Boolean = false,
    val coverFileId: Int = 0,
    val coverPath: String? = null,
    // Saved groups that were joined into this one, deleted when it is saved.
    val merged: List<String> = emptyList(),
    // What was saved when the draft was made, to notice later changes.
    val baseName: String = "",
    val baseEpisodes: List<Long> = emptyList()
)

internal data class Draft(
    val groups: List<DraftGroup>,
    // Scan results to tell the admin: videos without a name, unreadable ones, repeats.
    val report: String
) {
    fun group(sid: String): DraftGroup? = groups.firstOrNull { it.sid == sid }

    fun change(sid: String, edit: (DraftGroup) -> DraftGroup): Draft =
        copy(groups = groups.map { if (it.sid == sid) edit(it).copy(dirty = true) else it })

    fun changeEpisode(sid: String, main: Long, edit: (DraftEpisode) -> DraftEpisode): Draft =
        change(sid) { g -> g.copy(episodes = sortEpisodes(g.episodes.map { if (it.main == main) edit(it) else it })) }

    fun removeEpisode(sid: String, main: Long): Draft =
        change(sid) { g -> g.copy(episodes = g.episodes.filter { it.main != main }) }

    fun moveEpisode(from: String, main: Long, to: String): Draft {
        val ep = group(from)?.episodes?.firstOrNull { it.main == main } ?: return this
        return removeEpisode(from, main).change(to) { g -> g.copy(episodes = sortEpisodes((g.episodes + ep).distinctBy { it.main })) }
    }

    /** Puts one quality (or a whole single video) under another episode. */
    fun moveQuality(from: String, main: Long, id: Long, to: String, toMain: Long): Draft {
        val source = group(from)?.episodes?.firstOrNull { it.main == main } ?: return this
        val q = source.qualities.firstOrNull { it.id == id } ?: return this
        val target = group(to)?.episodes?.firstOrNull { it.main == toMain } ?: return this
        if (from == to && main == toMain) return this
        var label = q.label
        var n = 2
        while (target.qualities.any { it.label == label }) label = q.label + " (" + n++ + ")"
        val added = changeEpisode(to, toMain) { it.copy(qualities = it.qualities + q.copy(label = label)) }
        return added.removeQuality(from, main, id)
    }

    fun removeQuality(sid: String, main: Long, id: Long): Draft {
        val ep = group(sid)?.episodes?.firstOrNull { it.main == main } ?: return this
        val rest = ep.qualities.filter { it.id != id }
        if (rest.isEmpty()) return removeEpisode(sid, main)
        val newMain = if (id == main) rest.first().id else main
        return changeEpisode(sid, main) { it.copy(main = newMain, qualities = rest) }
    }

    /** Joins [from] into [to]. */
    fun merge(from: String, to: String): Draft {
        val source = group(from) ?: return this
        val gone = source.merged + (if (source.isNew) emptyList() else listOf(source.sid))
        return change(to) { g ->
            val have = g.episodes.map { it.main }.toSet()
            g.copy(
                episodes = sortEpisodes(g.episodes + source.episodes.filter { it.main !in have }),
                merged = g.merged + gone
            )
        }.let { d -> d.copy(groups = d.groups.filter { it.sid != from }) }
    }
}

internal fun sortEpisodes(list: List<DraftEpisode>): List<DraftEpisode> =
    list.sortedWith(compareBy<DraftEpisode>({ it.season ?: Int.MAX_VALUE }, { it.episode ?: Int.MAX_VALUE }))

/** Gaps in the numbers and numbers used twice. They do not stop saving. */
internal fun warningsOf(g: DraftGroup): List<String> {
    val out = ArrayList<String>()
    val numbered = g.episodes.filter { it.episode != null }
    for ((season, list) in numbered.groupBy { it.season }) {
        val prefix = if (season != null) "S" + season + " " else ""
        val have = list.map { it.episode!! }
        have.groupBy { it }.filter { it.value.size > 1 }.keys.sorted().forEach {
            out.add(prefix + "E" + it + " appears twice")
        }
        val low = have.minOrNull() ?: continue
        val high = have.maxOrNull() ?: continue
        if (high - low < 2000) {
            val missing = (low..high).filter { it !in have }
            if (missing.isNotEmpty()) {
                out.add("Missing: " + prefix + "E" + missing.take(12).joinToString() + (if (missing.size > 12) "..." else ""))
            }
        }
    }
    if (g.episodes.isEmpty()) out.add(if (g.isNew) "Empty group" else "Empty: saving deletes this group")
    return out
}

/**
 * The quality links that have to be written so the group's episodes are linked as drafted.
 * An empty list removes a link.
 */
private fun linkChanges(g: DraftGroup): Map<Long, List<QualityVariant>> {
    val sets = QualityStore.sets
    val out = LinkedHashMap<Long, List<QualityVariant>>()
    val mains = g.episodes.map { it.main }.toSet()
    for (ep in g.episodes) {
        val ids = ep.qualities.map { it.id }.toSet()
        // First take these videos out of any other link that still holds them.
        for ((key, list) in sets) {
            if (key == ep.main || key in mains || list.none { it.messageId in ids }) continue
            out[key] = if (key in ids) emptyList() else (out[key] ?: list).filter { it.messageId !in ids }
        }
        val wanted = ep.qualities.map { QualityVariant(it.id, it.label, it.height) }
        val old = sets[ep.main]
        // A single video keeps its quality, so it returns to the Quality tab if ungrouped.
        if (old == null || old.toSet() != wanted.toSet()) out[ep.main] = wanted
    }
    return out
}

/**
 * Saves one group: quality links, numbers, titles and pictures, then the group itself. What is
 * already saved is not sent again, so after a failure Save simply continues.
 */
internal suspend fun saveGroup(
    start: Draft,
    sid: String,
    update: (Draft) -> Unit,
    // Only the quality links and episode numbers, without a main group.
    linksOnly: Boolean = false,
    // Last, so callers can pass it as a trailing lambda.
    onStep: (String) -> Unit
): String? {
    var draft = start
    fun current(): DraftGroup = draft.group(sid)!!
    fun put(g: DraftGroup) {
        draft = draft.copy(groups = draft.groups.map { if (it.sid == sid) g else it })
        update(draft)
    }
    val first = draft.group(sid) ?: return null
    val live = SeriesRepository.series.value.firstOrNull { it.id == sid }
    if (!first.isNew) {
        val base = first.baseEpisodes.map { QualityStore.mainOf(it) }.distinct()
        val now = live?.episodeIds?.map { QualityStore.mainOf(it) }?.distinct()
        if (live == null || live.title != first.baseName || now != base) {
            return first.name + " was changed after this draft was made. Tap Rescan."
        }
    }
    if (first.name.isBlank()) return "A group has no name."

    val links = linkChanges(first).entries.toList().chunked(QUALITIES_PER_MESSAGE)
    for (chunk in links) {
        onStep(first.name + ": qualities...")
        val list = JSONArray()
        for ((main, variants) in chunk) {
            val v = JSONArray()
            variants.forEach { v.put(JSONObject().put("id", it.messageId).put("q", it.label).put("h", it.height)) }
            list.put(JSONObject().put("id", main).put("v", v))
        }
        val problem = send(JSONObject().put("type", "qualities").put("list", list))
        if (problem != null) return problem
        chunk.forEach { QualityStore.put(it.key, it.value) }
        delay(GAP_MS)
    }

    val badges = first.episodes.filter { SeriesRepository.badges.value[it.main] != it.badge }
    for (chunk in badges.chunked(BADGES_PER_MESSAGE)) {
        onStep(first.name + ": episode numbers...")
        val list = JSONArray()
        chunk.forEach {
            list.put(JSONArray().put(it.main).put(it.season ?: 0).put(it.episode ?: 0).put(it.absolute ?: 0))
        }
        val problem = send(JSONObject().put("type", "badges").put("list", list))
        if (problem != null) return problem
        chunk.forEach { SeriesRepository.setBadgeLocal(it.main, it.badge) }
        delay(GAP_MS)
    }

    if (linksOnly) return null

    for (ep in first.episodes) {
        if (ep.title == null && ep.thumbPath == null && !ep.clearThumb) continue
        onStep(first.name + ": title and picture of " + ep.name() + "...")
        val title = ep.title ?: ConfigRepository.overrides.value[ep.main]?.title ?: ""
        val problem = suspendCoroutine<String?> { next ->
            val done: (Boolean, String?) -> Unit = { ok, err -> next.resume(if (ok) null else err ?: "Failed to save.") }
            val path = ep.thumbPath
            if (path != null) {
                ConfigRepository.submitPhotoOverride(ep.main, title, path, done)
            } else {
                ConfigRepository.submitTextOverride(ep.main, title, ep.clearThumb, done)
            }
        }
        if (problem != null) return problem
        put(current().let { g ->
            g.copy(episodes = g.episodes.map {
                if (it.main == ep.main) it.copy(title = null, thumbPath = null, clearThumb = false) else it
            })
        })
        delay(GAP_MS)
    }

    val eps = first.episodes.map { it.main }
    if (eps.isNotEmpty()) {
        val same = live != null && live.title == first.name && live.kind == first.kind &&
            live.episodeIds == eps && first.coverPath == null
        if (!same) {
            onStep(first.name + ": group...")
            val problem = suspendCoroutine<String?> { next ->
                SeriesAdmin.save(sid, first.name, first.kind, eps, first.coverPath) { ok, err ->
                    next.resume(if (ok) null else err ?: "Failed to save.")
                }
            }
            if (problem != null) return problem
            SeriesRepository.upsertLocal(SeriesGroup(sid, first.name, first.coverFileId, eps, first.kind))
            delay(GAP_MS)
        }
        // Noted at once, so a later failure does not look like someone else's change.
        put(current().copy(isNew = false, coverPath = null, baseName = first.name, baseEpisodes = eps))
    }

    val gone = first.merged + (if (eps.isEmpty() && !first.isNew) listOf(sid) else emptyList())
    for (old in gone) {
        onStep(first.name + ": removing the old group...")
        val problem = suspendCoroutine<String?> { next ->
            SeriesAdmin.delete(old) { ok, err -> next.resume(if (ok) null else err ?: "Failed to delete.") }
        }
        if (problem != null) return problem
        SeriesRepository.removeLocal(old)
        delay(GAP_MS)
    }

    if (eps.isEmpty()) {
        draft = draft.copy(groups = draft.groups.filter { it.sid != sid })
        update(draft)
    } else {
        put(current().copy(dirty = false, merged = emptyList()))
    }
    return null
}

internal suspend fun send(json: JSONObject): String? = suspendCoroutine { next ->
    SeriesAdmin.sendText(json.toString()) { ok, err ->
        next.resume(if (ok) null else err ?: "Failed to save.")
    }
}

internal fun kindName(kind: String): String = when (kind) {
    GroupKind.FANDUB -> "FanDub"
    GroupKind.MOVIE -> "Movie"
    else -> "Series"
}
