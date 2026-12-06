package com.tgmedia.app.config

import com.tgmedia.app.BuildConfig
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.TdApi
import org.json.JSONObject

object ConfigRepository {
    private val _overrides = MutableStateFlow<Map<Long, MediaOverride>>(emptyMap())
    val overrides: StateFlow<Map<Long, MediaOverride>> = _overrides.asStateFlow()

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status.asStateFlow()

    private fun configChatId(): Long = BuildConfig.TG_CONFIG_CHANNEL_ID

    fun refresh() {
        val chatId = configChatId()
        if (chatId == 0L) {
            _status.value = "Config channel is not set up in this build."
            return
        }
        _status.value = "Loading overrides..."
        TelegramAuth.request(TdApi.GetChat(chatId)) { chatResult ->
            if (chatResult !is TdApi.Chat) {
                _status.value = "Could not open config channel. Make sure the account can see it."
                return@request
            }
            collectPage(chatId, 0L, linkedMapOf(), 0)
        }
    }

    private fun collectPage(chatId: Long, fromMessageId: Long, acc: LinkedHashMap<Long, MediaOverride>, pageCount: Int) {
        if (pageCount >= 20) {
            _overrides.value = acc.toMap()
            _status.value = "Loaded " + acc.size + " override(s)."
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
                _overrides.value = acc.toMap()
                _status.value = "Loaded " + acc.size + " override(s)."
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
            if (r.messages.size < 5) {
                _overrides.value = acc.toMap()
                _status.value = "Loaded " + acc.size + " override(s)."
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
        val chatId = configChatId()
        if (chatId == 0L) {
            onDone(false, "Config channel not set up")
            return
        }
        val json = JSONObject()
        json.put("id", targetMessageId)
        json.put("title", title)

        val formatted = TdApi.FormattedText()
        formatted.text = json.toString()
        formatted.entities = arrayOf()

        val inputText = TdApi.InputMessageText()
        inputText.text = formatted
        inputText.clearDraft = false

        val send = TdApi.SendMessage()
        send.chatId = chatId
        send.inputMessageContent = inputText

        TelegramAuth.request(send) { r ->
            if (r is TdApi.Message) {
                onDone(true, null)
            } else if (r is TdApi.Error) {
                onDone(false, (r.message ?: "Unknown error") + " (" + r.code + ")")
            } else {
                onDone(false, "No response from Telegram")
            }
        }
    }

    fun submitPhotoOverride(targetMessageId: Long, title: String, localImagePath: String, onDone: (Boolean, String?) -> Unit) {
        val chatId = configChatId()
        if (chatId == 0L) {
            onDone(false, "Config channel not set up")
            return
        }
        val json = JSONObject()
        json.put("id", targetMessageId)
        json.put("title", title)

        val formatted = TdApi.FormattedText()
        formatted.text = json.toString()
        formatted.entities = arrayOf()

        val inputFile = TdApi.InputFileLocal()
        inputFile.path = localImagePath

        val inputPhoto = TdApi.InputPhoto()
        inputPhoto.photo = inputFile

        val inputMessagePhoto = TdApi.InputMessagePhoto()
        inputMessagePhoto.photo = inputPhoto
        inputMessagePhoto.caption = formatted

        val send = TdApi.SendMessage()
        send.chatId = chatId
        send.inputMessageContent = inputMessagePhoto

        TelegramAuth.request(send) { r ->
            if (r is TdApi.Message) {
                onDone(true, null)
            } else if (r is TdApi.Error) {
                onDone(false, (r.message ?: "Unknown error") + " (" + r.code + ")")
            } else {
                onDone(false, "No response from Telegram")
            }
        }
    }
}
