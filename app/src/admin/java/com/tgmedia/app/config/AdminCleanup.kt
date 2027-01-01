package com.tgmedia.app.config

import com.tgmedia.app.BuildConfig
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** One config message that belongs to a group. */
private class GroupMessage(val id: Long, val type: String, val json: JSONObject)

/**
 * Deletes the old messages of one group, only after the new ones were sent. The newest group
 * message, its episode parts and the newest cover stay. If anything cannot be read, nothing is
 * deleted; the old messages do no harm and go at the next save.
 */
internal object ConfigCleanup {
    fun run(sid: String) {
        MainScope().launch { clean(sid) }
    }

    private suspend fun ask(query: TdApi.Function<*>): TdApi.Object? = suspendCoroutine { next ->
        TelegramAuth.request(query) { r -> next.resume(r as? TdApi.Object) }
    }

    private suspend fun clean(sid: String) {
        val username = BuildConfig.TG_CONFIG_CHANNEL_USERNAME.trim().removePrefix("@")
        if (username.isEmpty()) return
        val chat = ask(TdApi.SearchPublicChat(username)) as? TdApi.Chat ?: return

        // Newest first.
        val found = ArrayList<GroupMessage>()
        var from = 0L
        while (true) {
            val query = TdApi.GetChatHistory()
            query.chatId = chat.id
            query.fromMessageId = from
            query.offset = 0
            query.limit = 100
            query.onlyLocal = false
            val page = ask(query) as? TdApi.Messages ?: return
            if (page.messages.isNullOrEmpty()) break
            for (m in page.messages) {
                // Still being sent, or failed: not part of what is saved.
                if (m.sendingState == null) read(m, sid)?.let { found.add(it) }
            }
            val last = page.messages.last().id
            if (last == from) break
            from = last
        }

        val newest = found.firstOrNull { it.type == "series" } ?: return
        val deleted = newest.json.optBoolean("deleted", false)
        val keep = hashSetOf(newest.id)
        if (!deleted) {
            val ver = newest.json.optString("ver", "")
            if (newest.json.has("parts")) {
                val parts = found.filter { it.type == "eps" && it.json.optString("ver", "") == ver }
                val numbers = parts.map { it.json.optInt("n", -1) }.toSet()
                // A missing part means something is wrong, so leave everything as it is.
                if (!(0 until newest.json.optInt("parts")).all { it in numbers }) return
                parts.forEach { keep.add(it.id) }
            }
            found.firstOrNull { it.type == "cover" }?.let { keep.add(it.id) }
        }

        val old = found.filter {
            // Anything newer than the kept group message may belong to a save still running.
            it.id !in keep && when (it.type) {
                "series", "eps" -> it.id < newest.id
                "cover" -> true
                "hero" -> deleted
                else -> false
            }
        }.map { it.id }
        for (chunk in old.chunked(100)) {
            ask(TdApi.DeleteMessages(chat.id, chunk.toLongArray(), true))
        }
    }

    private fun read(m: TdApi.Message, sid: String): GroupMessage? {
        val content = m.content
        val text = when (content) {
            is TdApi.MessageText -> content.text?.text
            is TdApi.MessagePhoto -> content.caption?.text
            else -> null
        } ?: return null
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (json.optString("sid", "") != sid) return null
        return GroupMessage(m.id, json.optString("type", ""), json)
    }
}
