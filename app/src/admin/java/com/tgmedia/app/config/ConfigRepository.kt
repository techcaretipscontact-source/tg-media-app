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

    private const val NOT_SET_MESSAGE =
        "Config channel ID is missing or not a number. Set TG_CONFIG_CHANNEL_ID to the numeric ID (like -1001234567890) and rebuild."
    private const val NOT_FOUND_MESSAGE =
        "Config channel not found. Check the numeric ID (it starts with -100) and that this account is a member of the channel."

    private fun configChatId(): Long = BuildConfig.TG_CONFIG_CHANNEL_ID

    // TDLib only knows a chat after it has been loaded in this session.
    // Try GetChat first; if it fails, load the chat list and try again.
    private fun ensureChat(chatId: Long, onResult: (String?) -> Unit) {
        TelegramAuth.request(TdApi.GetChat(chatId)) { first ->
            if (first is TdApi.Chat) {
                onResult(null)
            } else {
                TelegramAuth.request(TdApi.LoadChats(TdApi.ChatListMain(), 200)) { _ ->
                    TelegramAuth.request(TdApi.GetChats(TdApi.ChatListMain(), 200)) { _ ->
                        TelegramAuth.request(TdApi.GetChat(chatId)) { second ->
                            if (second is TdApi.Chat) {
                                onResult(null)
                            } else {
                                onResult(NOT_FOUND_MESSAGE)
                            }
                        }
                    }
                }
            }
        }
    }

    fun refresh(onDone: (Boolean) -> Unit = {}) {
        val chatId = configChatId()
        if (chatId == 0L) {
            _status.value = NOT_SET_MESSAGE
            onDone(false)
            return
        }
        _status.value = "Loading overrides..."
        ensureChat(chatId) { problem ->
            if (problem != null) {
                _status.value = problem
                onDone(false)
                return@ensureChat
            }
            collectPage(chatId, 0L, linkedMapOf(), 0, onDone)
        }
    }

    private fun finish(acc: LinkedHashMap<Long, MediaOverride>) {
        _overrides.value = acc.toMap()
        _status.value = "Loaded " + acc.size + " override(s)."
    }

    private fun collectPage(chatId: Long, fromMessageId: Long, acc: LinkedHashMap<Long, MediaOverride>, pageCount: Int, onDone: (Boolean) -> Unit) {
        if (pageCount >= 20) {
            finish(acc)
            onDone(true)
            return
        }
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
                            thumbnailFileId = if (prev.thumbnailFileId != 0) prev.thumbnailFileId else parsed.second.thumbnailFileId
                        )
                    }
                }
            }
            val last = r.messages.last()
            if (last.id == fromMessageId) {
                finish(acc)
                onDone(true)
            } else {
                collectPage(chatId, last.id, acc, pageCount + 1, onDone)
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

    internal fun sendToConfig(content: TdApi.InputMessageContent, onDone: (Boolean, String?) -> Unit) {
        val chatId = configChatId()
        if (chatId == 0L) {
            onDone(false, NOT_SET_MESSAGE)
            return
        }
        ensureChat(chatId) { problem ->
            if (problem != null) {
                onDone(false, problem)
                return@ensureChat
            }
            val send = TdApi.SendMessage()
            send.chatId = chatId
            send.inputMessageContent = content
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

    fun submitTextOverride(targetMessageId: Long, title: String, onDone: (Boolean, String?) -> Unit) {
        val json = JSONObject()
        json.put("id", targetMessageId)
        json.put("title", title)

        val formatted = TdApi.FormattedText()
        formatted.text = json.toString()
        formatted.entities = arrayOf()

        val inputText = TdApi.InputMessageText()
        inputText.text = formatted
        inputText.clearDraft = false

        sendToConfig(inputText, onDone)
    }

    fun submitPhotoOverride(targetMessageId: Long, title: String, localImagePath: String, onDone: (Boolean, String?) -> Unit) {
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

        sendToConfig(inputMessagePhoto, onDone)
    }
}
