package com.tgmedia.app.config

import com.tgmedia.app.BuildConfig
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.TdApi
import org.json.JSONObject

// Standard build: read-only. Loads title/thumbnail overrides from the public config channel.
object ConfigRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _overrides = MutableStateFlow<Map<Long, MediaOverride>>(emptyMap())
    val overrides: StateFlow<Map<Long, MediaOverride>> = _overrides.asStateFlow()

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status.asStateFlow()

    fun refresh(onDone: (Boolean) -> Unit = {}) {
        val username = BuildConfig.TG_CONFIG_CHANNEL_USERNAME.trim().removePrefix("@")
        if (username.isEmpty()) {
            _status.value = "Config channel is not set up in this build."
            onDone(false)
            return
        }
        _status.value = "Loading overrides..."
        TelegramAuth.request(TdApi.SearchPublicChat(username)) { r ->
            if (r is TdApi.Chat) {
                // A viewer who has not joined the channel gets new posts only while the chat is open;
                // without this, the history can be an old copy saved on the phone.
                TelegramAuth.request(TdApi.OpenChat(r.id)) { }
                collectPage(r.id, 0L, linkedMapOf(), onDone)
                // Read once more shortly after, when Telegram has had time to bring the new posts.
                scope.launch {
                    delay(3_000)
                    collectPage(r.id, 0L, linkedMapOf()) { }
                }
            } else {
                _status.value = "Could not open the config channel."
                onDone(false)
            }
        }
    }

    // As read from the channel, before copies are folded into their main video.
    private var raw: Map<Long, MediaOverride> = emptyMap()

    /** Call again whenever the quality links change. */
    fun applyQualities() {
        _overrides.value = com.tgmedia.app.series.QualityStore.withCopies(raw)
    }

    private fun finish(acc: LinkedHashMap<Long, MediaOverride>) {
        raw = acc.toMap()
        applyQualities()
        _status.value = "Loaded " + acc.size + " override(s)."
    }

    private fun collectPage(chatId: Long, fromMessageId: Long, acc: LinkedHashMap<Long, MediaOverride>, onDone: (Boolean) -> Unit) {
        val query = TdApi.GetChatHistory()
        query.chatId = chatId
        query.fromMessageId = fromMessageId
        query.offset = 0
        query.limit = 100
        query.onlyLocal = false

        TelegramAuth.request(query) { r ->
            if (r !is TdApi.Messages) {
                if (_overrides.value.isEmpty()) finish(acc)
                onDone(false)
                return@request
            }
            if (r.messages.isNullOrEmpty()) {
                finish(acc)
                onDone(true)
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
                            // A newer "use original" hides every older custom picture.
                            thumbnailFileId = if (prev.thumbnailFileId != 0 || prev.thumbCleared) prev.thumbnailFileId else parsed.second.thumbnailFileId,
                            thumbCleared = prev.thumbCleared || (prev.thumbnailFileId == 0 && parsed.second.thumbCleared)
                        )
                    }
                }
            }
            val last = r.messages.last()
            if (last.id == fromMessageId) {
                finish(acc)
                onDone(true)
            } else {
                collectPage(chatId, last.id, acc, onDone)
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
            val cleared = obj.optBoolean("clearThumb", false)
            Pair(targetId, MediaOverride(title = title, thumbnailFileId = thumbFileId, thumbCleared = cleared))
        } catch (t: Throwable) {
            null
        }
    }

    fun submitTextOverride(targetMessageId: Long, title: String, clearThumb: Boolean, onDone: (Boolean, String?) -> Unit) {
        onDone(false, "Not available in this build")
    }

    fun submitPhotoOverride(targetMessageId: Long, title: String, localImagePath: String, onDone: (Boolean, String?) -> Unit) {
        onDone(false, "Not available in this build")
    }
}
