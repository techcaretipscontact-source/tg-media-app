package com.tgmedia.app.series

import com.tgmedia.app.BuildConfig
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.TdApi
import org.json.JSONObject

/** What a group is: a series, a movie or a fan dub. The admin chooses. */
object GroupKind {
    const val SERIES = "series"
    const val MOVIE = "movie"
    const val FANDUB = "fandub"

    fun normalize(raw: String?): String = when (raw) {
        MOVIE -> MOVIE
        FANDUB -> FANDUB
        else -> SERIES
    }
}

data class SeriesGroup(
    val id: String,
    val title: String,
    val coverFileId: Int,
    val episodeIds: List<Long>,
    val kind: String = GroupKind.SERIES
)

/** Season and episode numbers the admin typed for one video. Either or both may be missing. */
data class EpisodeBadge(val season: Int?, val episode: Int?, val absolute: Int? = null) {
    /** "S19 E20 (413)", "S1 E6", "E6", "S2", or null when there is nothing to show. */
    fun label(): String? {
        val s = season
        val e = episode
        val total = absolute?.let { " (" + it + ")" } ?: ""
        return when {
            s != null && e != null -> "S" + s + " E" + e + total
            e != null -> "E" + e + total
            s != null -> "S" + s
            else -> null
        }
    }
}

/** What the admin picked for Home. A null list means the admin has not chosen yet. */
data class HomeConfig(
    val featured: List<String>?,
    val latest: List<Long>?
)

// Admin picks videos here before creating a group.
object GroupSelection {
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _selected = MutableStateFlow<List<Long>>(emptyList())
    val selected: StateFlow<List<Long>> = _selected.asStateFlow()

    /** The open tab of the admin's video page: 0 all videos, 1 quality sets, 2 main groups. */
    private val _tab = MutableStateFlow(0)
    val tab: StateFlow<Int> = _tab.asStateFlow()

    /** A selection belongs to one tab, so changing the tab drops it. */
    fun showTab(index: Int) {
        if (index == _tab.value) return
        cancel()
        _tab.value = index
    }

    fun start() {
        _selected.value = emptyList()
        _active.value = true
    }

    fun cancel() {
        _active.value = false
        _selected.value = emptyList()
    }

    fun toggle(id: Long) {
        val cur = _selected.value
        _selected.value = if (cur.contains(id)) cur - id else cur + id
    }
}

// Reads everything the admin saved in the public config channel. All of it is plain text messages:
//   group:   {"type":"series","sid":"abc","title":"Name","kind":"movie","eps":[1,2,3]}  ("deleted":true removes it)
//   cover:   photo message with caption {"type":"cover","sid":"abc"}
//   hero:    photo message with caption {"type":"hero","sid":"abc"}  (text with "clear":true removes it)
//   home:    {"type":"home","featured":["abc","def"],"latest":[11,22,33]}
//   badge:   {"type":"badge","id":11,"s":1,"e":6,"a":413}  ("clear":true removes it)
//   badges:  {"type":"badges","list":[[id,season,episode,absolute]]}  (0 means no number)
//   qualities: {"type":"qualities","list":[{"id":11,"v":[...]}]}
// A long group is split: first {"type":"eps","sid":"abc","ver":"x","n":0,"eps":[...]} messages,
// then the "series" message with "ver" and "parts" in place of "eps".
// Messages arrive newest first, so the first value seen for a field wins.
object SeriesRepository {
    private val _series = MutableStateFlow<List<SeriesGroup>>(emptyList())
    val series: StateFlow<List<SeriesGroup>> = _series.asStateFlow()

    private val _home = MutableStateFlow(HomeConfig(null, null))
    val home: StateFlow<HomeConfig> = _home.asStateFlow()

    private val _badges = MutableStateFlow<Map<Long, EpisodeBadge>>(emptyMap())
    val badges: StateFlow<Map<Long, EpisodeBadge>> = _badges.asStateFlow()

    /** The admin's own hero photo of a group: group id to photo file id. */
    private val _heroes = MutableStateFlow<Map<String, Int>>(emptyMap())
    val heroes: StateFlow<Map<String, Int>> = _heroes.asStateFlow()

    /** Videos the admin deleted or set aside as repeats. None of them are listed. */
    private val _hidden = MutableStateFlow<Set<Long>>(emptySet())
    val hidden: StateFlow<Set<Long>> = _hidden.asStateFlow()

    /** The hidden videos that were also removed from the channel for good. */
    private val _purged = MutableStateFlow<Set<Long>>(emptySet())
    val purged: StateFlow<Set<Long>> = _purged.asStateFlow()

    fun hideLocal(ids: List<Long>) {
        _hidden.value = _hidden.value + ids
    }

    fun restoreLocal(ids: List<Long>) {
        _hidden.value = _hidden.value - ids.toSet()
    }

    fun purgeLocal(ids: List<Long>) {
        _hidden.value = _hidden.value + ids
        _purged.value = _purged.value + ids
    }

    private const val RESTORED = 0
    private const val HIDDEN = 1
    private const val PURGED = 2

    private class Acc {
        var seen = false
        var deleted = false
        var title: String? = null
        var eps: List<Long>? = null
        var cover = 0
        var kind: String? = null
        // Set when the newest episode list is split into parts.
        var ver: String? = null
        var parts = 0
    }

    private class Collected {
        val groups = LinkedHashMap<String, Acc>()
        var featured: List<String>? = null
        var latest: List<Long>? = null
        // The newest word on each video: restored, hidden or purged.
        val hidden = HashMap<Long, Int>()
        val badges = HashMap<Long, EpisodeBadge?>()
        val qualities = HashMap<Long, List<QualityVariant>>()
        // 0 means the photo was removed.
        val heroes = HashMap<String, Int>()
        // Key: sid|ver, then part number.
        val epsParts = HashMap<String, HashMap<Int, List<Long>>>()
    }

    fun refresh(onDone: (Boolean) -> Unit = {}) {
        val username = BuildConfig.TG_CONFIG_CHANNEL_USERNAME.trim().removePrefix("@")
        if (username.isEmpty()) {
            onDone(false)
            return
        }
        TelegramAuth.request(TdApi.SearchPublicChat(username)) { r ->
            if (r is TdApi.Chat) {
                collectPage(r.id, 0L, Collected(), onDone)
            } else {
                onDone(false)
            }
        }
    }

    fun upsertLocal(group: SeriesGroup) {
        val cur = _series.value
        _series.value = if (cur.any { it.id == group.id }) {
            cur.map { if (it.id == group.id) group else it }
        } else {
            listOf(group) + cur
        }
    }

    fun removeLocal(id: String) {
        _series.value = _series.value.filter { it.id != id }
    }

    fun setHomeLocal(config: HomeConfig) {
        _home.value = config
    }

    fun setBadgeLocal(id: Long, badge: EpisodeBadge?) {
        val cur = HashMap(_badges.value)
        if (badge == null || badge.label() == null) {
            cur.remove(id)
        } else {
            cur[id] = badge
        }
        _badges.value = cur
    }

    private fun finish(c: Collected, complete: Boolean = true) {
        // First, so groups and Home below point at main videos only.
        if (complete) {
            QualityStore.replaceAll(c.qualities)
        } else {
            // Keep the saved links for anything the failed load did not reach.
            QualityStore.replaceAll(QualityStore.sets + c.qualities, save = false)
        }
        ConfigRepository.applyQualities()
        // A main video with no number of its own takes the one set on a copy.
        for ((main, list) in QualityStore.sets) {
            if (c.badges.containsKey(main)) continue
            list.firstNotNullOfOrNull { c.badges[it.messageId] }?.let { c.badges[main] = it }
        }
        val result = ArrayList<SeriesGroup>()
        for ((sid, a) in c.groups) {
            val t = a.title
            val ver = a.ver
            val full = if (ver == null) a.eps else {
                val parts = c.epsParts[sid + "|" + ver]
                if (parts != null && (0 until a.parts).all { it in parts }) {
                    (0 until a.parts).flatMap { parts.getValue(it) }
                } else null
            }
            val eps = full?.map { QualityStore.mainOf(it) }?.distinct()
            if (a.seen && !a.deleted && !t.isNullOrBlank() && !eps.isNullOrEmpty()) {
                result.add(SeriesGroup(sid, t, a.cover, eps, GroupKind.normalize(a.kind)))
            }
        }
        _series.value = result
        val hiddenNow = c.hidden.filterValues { it != RESTORED }.keys
        val purgedNow = c.hidden.filterValues { it == PURGED }.keys
        // A half load must not bring back what is already hidden.
        _hidden.value = if (complete) hiddenNow.toSet() else _hidden.value + hiddenNow
        _purged.value = if (complete) purgedNow.toSet() else _purged.value + purgedNow
        _home.value = HomeConfig(c.featured, c.latest?.map { QualityStore.mainOf(it) }?.distinct())
        val map = HashMap<Long, EpisodeBadge>()
        for ((id, badge) in c.badges) {
            if (badge != null && badge.label() != null) {
                map[id] = badge
            }
        }
        _badges.value = map
        _heroes.value = c.heroes.filterValues { it != 0 }
    }

    private fun collectPage(chatId: Long, fromMessageId: Long, c: Collected, onDone: (Boolean) -> Unit) {
        val query = TdApi.GetChatHistory()
        query.chatId = chatId
        query.fromMessageId = fromMessageId
        query.offset = 0
        query.limit = 100
        query.onlyLocal = false

        TelegramAuth.request(query) { r ->
            if (r !is TdApi.Messages) {
                // A failed page must not wipe what is already on screen.
                if (_series.value.isEmpty()) finish(c, complete = false)
                onDone(false)
                return@request
            }
            if (r.messages.isNullOrEmpty()) {
                finish(c)
                onDone(true)
                return@request
            }
            for (m in r.messages) {
                absorb(m, c)
            }
            val last = r.messages.last()
            if (last.id == fromMessageId) {
                finish(c)
                onDone(true)
            } else {
                collectPage(chatId, last.id, c, onDone)
            }
        }
    }

    private fun absorb(m: TdApi.Message, c: Collected) {
        val content = m.content
        val text: String
        var photoId = 0
        when (content) {
            is TdApi.MessageText -> {
                text = content.text?.text ?: return
            }
            is TdApi.MessagePhoto -> {
                text = content.caption?.text ?: return
                val best = content.photo?.sizes?.maxByOrNull { it.width.toLong() * it.height.toLong() }
                photoId = best?.photo?.id ?: 0
            }
            else -> return
        }
        try {
            val obj = JSONObject(text)
            val type = obj.optString("type", "")

            if (type == "home" && content is TdApi.MessageText) {
                if (c.featured == null && obj.has("featured")) {
                    val arr = obj.getJSONArray("featured")
                    val list = ArrayList<String>()
                    for (i in 0 until arr.length()) {
                        list.add(arr.getString(i))
                    }
                    c.featured = list
                }
                if (c.latest == null && obj.has("latest")) {
                    val arr = obj.getJSONArray("latest")
                    val list = ArrayList<Long>()
                    for (i in 0 until arr.length()) {
                        list.add(arr.getLong(i))
                    }
                    c.latest = list
                }
                return
            }

            val mark = when (type) {
                "unhidden" -> RESTORED
                "hidden" -> HIDDEN
                "purged" -> PURGED
                else -> null
            }
            if (mark != null && content is TdApi.MessageText) {
                val list = obj.getJSONArray("ids")
                for (i in 0 until list.length()) {
                    val hiddenId = list.getLong(i)
                    if (!c.hidden.containsKey(hiddenId)) c.hidden[hiddenId] = mark
                }
                return
            }

            if (type == "badge" && content is TdApi.MessageText) {
                val id = obj.optLong("id", 0L)
                if (id != 0L && !c.badges.containsKey(id)) {
                    if (obj.optBoolean("clear", false)) {
                        c.badges[id] = null
                    } else {
                        val s = if (obj.has("s") && !obj.isNull("s")) obj.getInt("s") else null
                        val e = if (obj.has("e") && !obj.isNull("e")) obj.getInt("e") else null
                        val total = if (obj.has("a") && !obj.isNull("a")) obj.getInt("a") else null
                        c.badges[id] = EpisodeBadge(s, e, total)
                    }
                }
                return
            }

            if (type == "badges" && content is TdApi.MessageText) {
                val list = obj.getJSONArray("list")
                for (i in 0 until list.length()) {
                    val b = list.getJSONArray(i)
                    val id = b.getLong(0)
                    if (!c.badges.containsKey(id)) {
                        c.badges[id] = EpisodeBadge(
                            b.optInt(1, 0).takeIf { it > 0 },
                            b.optInt(2, 0).takeIf { it > 0 },
                            b.optInt(3, 0).takeIf { it > 0 }
                        )
                    }
                }
                return
            }

            if (type == "qualities" && content is TdApi.MessageText) {
                val list = obj.getJSONArray("list")
                for (i in 0 until list.length()) {
                    absorbQuality(list.getJSONObject(i), c)
                }
                return
            }

            if (type == "quality" && content is TdApi.MessageText) {
                absorbQuality(obj, c)
                return
            }

            val sid = obj.optString("sid", "")
            if (sid.isEmpty()) return
            if (type == "hero") {
                if (!c.heroes.containsKey(sid)) {
                    if (obj.optBoolean("clear", false)) {
                        c.heroes[sid] = 0
                    } else if (photoId != 0) {
                        c.heroes[sid] = photoId
                    }
                }
                return
            }
            if (type == "eps" && content is TdApi.MessageText) {
                val arr = obj.getJSONArray("eps")
                val key = sid + "|" + obj.getString("ver")
                c.epsParts.getOrPut(key) { HashMap() }[obj.getInt("n")] =
                    (0 until arr.length()).map { arr.getLong(it) }
                return
            }
            if (type == "series" && content is TdApi.MessageText) {
                val a = c.groups.getOrPut(sid) { Acc() }
                if (!a.seen) {
                    a.seen = true
                    a.deleted = obj.optBoolean("deleted", false)
                }
                if (a.title == null && obj.has("title")) {
                    a.title = obj.optString("title")
                }
                if (a.kind == null && obj.has("kind")) {
                    a.kind = obj.optString("kind")
                }
                // An older full list must not replace a newer split one, and the other way round.
                if (a.eps == null && a.ver == null && obj.has("parts")) {
                    a.ver = obj.getString("ver")
                    a.parts = obj.getInt("parts")
                }
                if (a.eps == null && a.ver == null && obj.has("eps")) {
                    val arr = obj.getJSONArray("eps")
                    val list = ArrayList<Long>()
                    for (i in 0 until arr.length()) {
                        list.add(arr.getLong(i))
                    }
                    a.eps = list
                }
            } else if (type == "cover" && photoId != 0) {
                val a = c.groups.getOrPut(sid) { Acc() }
                if (a.cover == 0) {
                    a.cover = photoId
                }
            }
        } catch (t: Throwable) {
            // not one of our messages, ignore
        }
    }

    private fun absorbQuality(obj: JSONObject, c: Collected) {
        val id = obj.optLong("id", 0L)
        if (id == 0L || c.qualities.containsKey(id)) return
        val arr = obj.getJSONArray("v")
        c.qualities[id] = (0 until arr.length()).map {
            val v = arr.getJSONObject(it)
            val q = v.getString("q")
            val h = v.optInt("h", 0)
            if (h > 0) QualityVariant(v.getLong("id"), q, h) else QualityVariant(v.getLong("id"), q)
        }
    }
}
