package com.tgmedia.app.series

import com.tgmedia.app.BuildConfig
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.TdApi
import org.json.JSONObject

data class SeriesGroup(
    val id: String,
    val title: String,
    val coverFileId: Int,
    val episodeIds: List<Long>
)

// Admin picks videos here before creating a group.
object GroupSelection {
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _selected = MutableStateFlow<List<Long>>(emptyList())
    val selected: StateFlow<List<Long>> = _selected.asStateFlow()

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

// Reads series (groups) from the public config channel.
// Text message:  {"type":"series","sid":"abc","title":"Name","eps":[1,2,3]}   (add "deleted":true to remove)
// Photo message: caption {"type":"cover","sid":"abc"}  (the photo is the cover)
object SeriesRepository {
    private val _series = MutableStateFlow<List<SeriesGroup>>(emptyList())
    val series: StateFlow<List<SeriesGroup>> = _series.asStateFlow()

    private class Acc {
        var seen = false
        var deleted = false
        var title: String? = null
        var eps: List<Long>? = null
        var cover = 0
    }

    fun refresh() {
        val username = BuildConfig.TG_CONFIG_CHANNEL_USERNAME.trim().removePrefix("@")
        if (username.isEmpty()) return
        TelegramAuth.request(TdApi.SearchPublicChat(username)) { r ->
            if (r is TdApi.Chat) {
                collectPage(r.id, 0L, LinkedHashMap(), 0)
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

    private fun finish(acc: LinkedHashMap<String, Acc>) {
        val result = ArrayList<SeriesGroup>()
        for ((sid, a) in acc) {
            val t = a.title
            val eps = a.eps
            if (a.seen && !a.deleted && !t.isNullOrBlank() && !eps.isNullOrEmpty()) {
                result.add(SeriesGroup(sid, t, a.cover, eps))
            }
        }
        _series.value = result
    }

    private fun collectPage(chatId: Long, fromMessageId: Long, acc: LinkedHashMap<String, Acc>, pageCount: Int) {
        if (pageCount >= 20) {
            finish(acc)
            return
        }
        val query = TdApi.GetChatHistory()
        query.chatId = chatId
        query.fromMessageId = fromMessageId
        query.offset = 0
        query.limit = 100
        query.onlyLocal = false

        TelegramAuth.request(query) { r ->
            if (r !is TdApi.Messages || r.messages.isNullOrEmpty()) {
                finish(acc)
                return@request
            }
            for (m in r.messages) {
                absorb(m, acc)
            }
            val last = r.messages.last()
            if (last.id == fromMessageId) {
                finish(acc)
            } else {
                collectPage(chatId, last.id, acc, pageCount + 1)
            }
        }
    }

    // Messages arrive newest first, so the first value seen for a field wins.
    private fun absorb(m: TdApi.Message, acc: LinkedHashMap<String, Acc>) {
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
            val sid = obj.optString("sid", "")
            if (sid.isEmpty()) return
            if (type == "series" && content is TdApi.MessageText) {
                val a = acc.getOrPut(sid) { Acc() }
                if (!a.seen) {
                    a.seen = true
                    a.deleted = obj.optBoolean("deleted", false)
                }
                if (a.title == null && obj.has("title")) {
                    a.title = obj.optString("title")
                }
                if (a.eps == null && obj.has("eps")) {
                    val arr = obj.getJSONArray("eps")
                    val list = ArrayList<Long>()
                    for (i in 0 until arr.length()) {
                        list.add(arr.getLong(i))
                    }
                    a.eps = list
                }
            } else if (type == "cover" && photoId != 0) {
                val a = acc.getOrPut(sid) { Acc() }
                if (a.cover == 0) {
                    a.cover = photoId
                }
            }
        } catch (t: Throwable) {
            // not a series message, ignore
        }
    }
}
