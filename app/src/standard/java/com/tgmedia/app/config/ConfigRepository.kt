package com.tgmedia.app.config

import com.tgmedia.app.BuildConfig
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.TdApi
import org.json.JSONObject

// Standard build: read-only. Loads title/thumbnail overrides from the public config channel.
object ConfigRepository {
    private val _overrides = MutableStateFlow<Map<Long, MediaOverride>>(emptyMap())
    val overrides: StateFlow<Map<Long, MediaOverride>> = _overrides.asStateFlow()

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status.asStateFlow()

    fun refresh() {
        val username = BuildConfig.TG_CONFIG_CHANNEL_USERNAME.trim().removePrefix("@")
        if (username.isEmpty()) {
            _status.value = "Config channel is not set up in this build."
            return
        }
        _status.value = "Loading overrides..."
        TelegramAuth.request(TdApi.SearchPublicChat(username)) { r ->
            if (r is TdApi.Chat) {
                collectPage(r.id, 0L, linkedMapOf(), 0)
            } else {
                _status.value = "Could not open the config channel."
            }
        }
    }

    private fun finish(acc: LinkedHashMap<Long, MediaOverride>) {
        _overrides.value = acc.toMap()
        _status.value = "Loaded " + acc.size + " override(s)."
    }

    private fun collectPage(chatId: Long, fromMessageId: Long, acc: LinkedHashMap<Long, MediaOverride>, pageCount: Int) {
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
                val parsed = parseMessage(m)
                if (parsed != null) {
                    val prev = acc[parsed.first]
                    if (prev == null) {
                        acc[parsed.first] = parsed.second
                    } else {
                        acc[parsed.first] = MediaOverride(
                            title = prev.title ?: parsed.second.title,
                            thumbnailFileId = if (prev.thumbnailFileId != 0) prev.thumbnailFileId else parsed.second.thumbnailFileId
                        )
                    }
                }
            }
            val last = r.messages.last()
            if (last.id == fromMessageId) {
                finish(acc)
            } else {
                collectPage(chatId, last.id, acc, pageCount + 1)
            }
        }
    }

    private fun parseMessage(m: TdApi.Message): Pair<Long, MediaOverride>? {
        val content = m.content
        val jsonText: String
        var thumbFileId = 0
        when (content) {
            is TdApi.MessageText -> {
                jsonText = content.text?.text ?: return null
            }
            is TdApi.MessagePhoto -> {
                jsonText = content.caption?.text ?: return null
                val sizes = content.photo?.sizes
                val best = sizes?.maxByOrNull { it.width.toLong() * it.height.toLong() }
                thumbFileId = best?.photo?.id ?: 0
            }
            else -> return null
        }
        return try {
            val obj = JSONObject(jsonText)
            val targetId = obj.getLong("id")
            val title = if (obj.isNull("title")) null else obj.optString("title", null)
            Pair(targetId, MediaOverride(title = title, thumbnailFileId = thumbFileId))
        } catch (t: Throwable) {
            null
        }
    }

    fun submitTextOverride(targetMessageId: Long, title: String, onDone: (Boolean, String?) -> Unit) {
        onDone(false, "Not available in this build")
    }

    fun submitPhotoOverride(targetMessageId: Long, title: String, localImagePath: String, onDone: (Boolean, String?) -> Unit) {
        onDone(false, "Not available in this build")
    }
}
