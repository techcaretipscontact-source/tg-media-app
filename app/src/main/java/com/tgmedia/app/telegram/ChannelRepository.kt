package com.tgmedia.app.telegram

import com.tgmedia.app.series.EpisodeBadge
import com.tgmedia.app.BuildConfig
import com.tgmedia.app.series.CaptionParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.drinkless.tdlib.TdApi
import java.util.concurrent.atomic.AtomicBoolean

data class MediaItem(
    val messageId: Long,
    val isVideo: Boolean,
    val caption: String,
    val date: Int,
    val sizeBytes: Long,
    val durationSec: Int,
    val canBeSaved: Boolean,
    val videoFileId: Int,
    val photoFileId: Int,
    val miniThumbnail: ByteArray?,
    val thumbnailFileId: Int,
    // fix2: set for a downloaded entry so the player can read the file straight from disk
    val localPath: String? = null,
    // Phase 2: the video/photo file's own stable id (TdApi.File.remote.uniqueId), used to check
    // a saved download still points at the same real file before it is reused or overwritten.
    val uniqueId: String = "",
    // Season and episode read from the full caption, before it is shortened for viewers. Used
    // when the admin has not saved a number for this video.
    val number: EpisodeBadge? = null
)

sealed interface ChannelState {
    data object Idle : ChannelState
    data object Loading : ChannelState
    data object NotFound : ChannelState
    data object NotMember : ChannelState
    data class Failed(val message: String) : ChannelState
    data class Ready(
        val title: String,
        val protectedContent: Boolean,
        val items: List<MediaItem>,
        val loadingMore: Boolean,
        val endReached: Boolean,
        val error: String?,
        val query: String
    ) : ChannelState
}

object ChannelRepository {
    private val _state = MutableStateFlow<ChannelState>(ChannelState.Idle)
    val state: StateFlow<ChannelState> = _state.asStateFlow()

    private const val PAGE_SIZE = 30

    // Part B: fetchByIds used to silently drop an id whenever its chunk request failed outright
    // or TDLib returned a null message for it - the caller (e.g. the Download sheet) had no way to
    // tell "episode doesn't exist" from "the request just failed". Missing ids are now re-requested,
    // up to this many extra passes, before being given up on for good.
    private const val MAX_FETCH_RETRIES = 2

    @Volatile private var generation = 0
    private var chatId = 0L
    private var nextFrom = 0L
    private var reachedEnd = false
    private val busy = AtomicBoolean(false)
    private var currentQuery = ""

    fun reset() {
        generation++
        busy.set(false)
        chatId = 0L
        nextFrom = 0L
        reachedEnd = false
        currentQuery = ""
        _state.value = ChannelState.Idle
    }

    fun videoItems(): List<MediaItem> {
        val s = _state.value
        return if (s is ChannelState.Ready) {
            s.items.filter { it.isVideo && it.videoFileId != 0 && it.messageId !in com.tgmedia.app.series.SeriesRepository.hidden.value && !com.tgmedia.app.series.QualityStore.isCopy(it.messageId) }
        } else emptyList()
    }

    fun connect() {
        reset()
        val gen = generation
        _state.value = ChannelState.Loading
        val username = BuildConfig.TG_CHANNEL.trim().removePrefix("@")
        if (username.isEmpty()) {
            _state.value = ChannelState.Failed("Channel is not configured in this build")
            return
        }
        TelegramAuth.request(TdApi.SearchPublicChat(username)) { r ->
            if (gen != generation) return@request
            when (r) {
                is TdApi.Chat -> open(r)
                is TdApi.Error -> {
                    val m = r.message ?: ""
                    _state.value = if (r.code == 400 || m.contains("USERNAME")) {
                        ChannelState.NotFound
                    } else {
                        ChannelState.Failed(m + " (" + r.code + ")")
                    }
                }
                else -> _state.value = ChannelState.Failed("Could not reach Telegram. Check your connection and tap Refresh.")
            }
        }
    }

    /** The channel is public: anyone who is logged in may view it, joined or not. */
    private fun open(chat: TdApi.Chat) {
        chatId = chat.id
        // Without joining, Telegram sends new posts only while the chat is open.
        TelegramAuth.request(TdApi.OpenChat(chat.id)) { }
        _state.value = ChannelState.Ready(
            title = chat.title ?: "Channel",
            protectedContent = chat.hasProtectedContent,
            items = emptyList(),
            loadingMore = false,
            endReached = false,
            error = null,
            query = ""
        )
        loadMore()
    }

    /** Starts a new search within the channel. Pass "" to clear the search and show the normal list. */
    fun search(query: String) {
        val cur = _state.value
        if (cur !is ChannelState.Ready) return
        generation++
        val gen = generation
        busy.set(false)
        nextFrom = 0L
        reachedEnd = false
        currentQuery = query
        _state.value = cur.copy(items = emptyList(), loadingMore = false, endReached = false, error = null, query = query)
        loadMore()
    }

    /** Re-reads the newest page while the current list stays on screen. */
    fun refresh(onDone: (Boolean) -> Unit) {
        if (_state.value !is ChannelState.Ready) {
            onDone(false)
            return
        }
        generation++
        val gen = generation
        busy.set(true)
        val query = TdApi.SearchChatMessages(
            chatId, null, "", null, 0L, 0, PAGE_SIZE, TdApi.SearchMessagesFilterPhotoAndVideo()
        )
        TelegramAuth.request(query) { r ->
            if (gen != generation) {
                onDone(false)
                return@request
            }
            if (r is TdApi.FoundChatMessages) {
                val newItems = r.messages.mapNotNull { toItem(it) }
                nextFrom = r.nextFromMessageId
                reachedEnd = nextFrom == 0L || r.messages.isEmpty()
                currentQuery = ""
                _state.update { cur ->
                    if (cur is ChannelState.Ready) {
                        cur.copy(items = newItems, loadingMore = false, endReached = reachedEnd, error = null, query = "")
                    } else cur
                }
            } else {
                _state.update { cur ->
                    if (cur is ChannelState.Ready) cur.copy(loadingMore = false) else cur
                }
            }
            busy.set(false)
            onDone(r is TdApi.FoundChatMessages)
        }
    }

    fun loadMore() {
        val gen = generation
        if (_state.value !is ChannelState.Ready) return
        if (reachedEnd) return
        if (!busy.compareAndSet(false, true)) return
        _state.update { cur ->
            if (cur is ChannelState.Ready) cur.copy(loadingMore = true, error = null) else cur
        }
        val query = TdApi.SearchChatMessages(
            chatId,
            null,
            currentQuery,
            null,
            nextFrom,
            0,
            PAGE_SIZE,
            TdApi.SearchMessagesFilterPhotoAndVideo()
        )
        TelegramAuth.request(query) { r ->
            if (gen != generation) return@request
            when (r) {
                is TdApi.FoundChatMessages -> {
                    val newItems = r.messages.mapNotNull { toItem(it) }
                    nextFrom = r.nextFromMessageId
                    val end = nextFrom == 0L || r.messages.isEmpty()
                    reachedEnd = end
                    _state.update { cur ->
                        if (cur is ChannelState.Ready) {
                            cur.copy(
                                items = cur.items + newItems,
                                loadingMore = false,
                                endReached = end,
                                error = null
                            )
                        } else cur
                    }
                }
                is TdApi.Error -> {
                    val msg = (r.message ?: "") + " (" + r.code + ")"
                    _state.update { cur ->
                        if (cur is ChannelState.Ready) cur.copy(loadingMore = false, error = msg) else cur
                    }
                }
                else -> _state.update { cur ->
                    if (cur is ChannelState.Ready) cur.copy(loadingMore = false, error = "No response. Check your connection.") else cur
                }
            }
            busy.set(false)
        }
    }

    /**
     * Loads specific messages of the media channel by id and returns them in the same order as ids.
     * Part B: ids whose chunk failed outright, or whose message came back null, are retried (up to
     * [MAX_FETCH_RETRIES] extra passes) instead of being silently dropped - only the ids still
     * missing after one pass are re-requested on the next, not the whole original list.
     */
    fun fetchByIds(ids: List<Long>, onDone: (List<MediaItem>) -> Unit) {
        if (ids.isEmpty()) {
            onDone(emptyList())
            return
        }
        // The channel may not be connected yet: find it first instead of returning nothing.
        withChat { cid ->
            if (cid == 0L) {
                onDone(emptyList())
                return@withChat
            }
            val byId = HashMap<Long, MediaItem>()
            val finish = { onDone(ids.mapNotNull { byId[it] }) }
            fetchWithRetries(cid, ids.distinct(), byId, attempt = 0) {
                val missing = ids.filter { !byId.containsKey(it) }.toHashSet()
                // Second way: read the channel history and pick the wanted messages out of it.
                if (missing.isEmpty()) finish() else scanHistory(cid, 0L, missing, byId, finish)
            }
        }
    }

    /** The last Telegram error seen while loading videos by id, shown on the error screen. */
    @Volatile var lastFetchError: String = "none"
        private set

    private fun withChat(onChat: (Long) -> Unit) {
        if (chatId != 0L) {
            onChat(chatId)
            return
        }
        val username = BuildConfig.TG_CHANNEL.trim().removePrefix("@")
        TelegramAuth.request(TdApi.SearchPublicChat(username)) { r ->
            if (r is TdApi.Chat) {
                chatId = r.id
                TelegramAuth.request(TdApi.OpenChat(r.id)) { }
                onChat(r.id)
            } else {
                if (r is TdApi.Error) lastFetchError = "channel: " + r.code + " " + r.message
                onChat(0L)
            }
        }
    }

    private fun scanHistory(
        cid: Long,
        from: Long,
        missing: HashSet<Long>,
        byId: HashMap<Long, MediaItem>,
        done: () -> Unit
    ) {
        val query = TdApi.GetChatHistory()
        query.chatId = cid
        query.fromMessageId = from
        query.offset = 0
        query.limit = 100
        query.onlyLocal = false
        TelegramAuth.request(query) { r ->
            if (r !is TdApi.Messages || r.messages.isEmpty()) {
                if (r is TdApi.Error) lastFetchError = "history: " + r.code + " " + r.message
                done()
                return@request
            }
            for (m in r.messages) {
                if (missing.remove(m.id)) toItem(m)?.let { byId[m.id] = it }
            }
            val last = r.messages.last().id
            // Stop once everything is found or the history is older than every wanted id.
            if (missing.isEmpty() || last == from || last <= missing.minOf { it }) {
                done()
            } else {
                scanHistory(cid, last, missing, byId, done)
            }
        }
    }

    private fun fetchWithRetries(
        cid: Long,
        pending: List<Long>,
        byId: HashMap<Long, MediaItem>,
        attempt: Int,
        done: () -> Unit
    ) {
        if (pending.isEmpty()) {
            done()
            return
        }
        fetchChunk(cid, pending.chunked(100), 0, byId) {
            val stillMissing = pending.filter { !byId.containsKey(it) }
            if (stillMissing.isEmpty() || attempt >= MAX_FETCH_RETRIES) {
                done()
            } else {
                fetchWithRetries(cid, stillMissing, byId, attempt + 1, done)
            }
        }
    }

    private fun fetchChunk(cid: Long, chunks: List<List<Long>>, index: Int, byId: HashMap<Long, MediaItem>, done: () -> Unit) {
        if (index >= chunks.size) {
            done()
            return
        }
        TelegramAuth.request(TdApi.GetMessages(cid, chunks[index].toLongArray())) { r ->
            if (r is TdApi.Messages) {
                for (m in r.messages) {
                    if (m != null) {
                        val item = toItem(m)
                        if (item != null) {
                            byId[item.messageId] = item
                        }
                    }
                }
            }
            if (r is TdApi.Error) lastFetchError = "messages: " + r.code + " " + r.message
            fetchChunk(cid, chunks, index + 1, byId, done)
        }
    }

    private val knownItems = java.util.concurrent.ConcurrentHashMap<Int, MediaItem>()

    /** A video the app has already seen, found by its file id. */
    fun knownItem(fileId: Int): MediaItem? = knownItems[fileId]

    /** The single media channel's chat id, once connected this session (0 if not yet known). */
    fun currentChatId(): Long = chatId

    /** Phase 2: turns a TdApi.Message (from GetMessage/GetMessageLocally) back into a MediaItem. */
    fun itemFromMessage(m: TdApi.Message): MediaItem? = toItemRaw(m)

    private fun toItem(m: TdApi.Message): MediaItem? {
        val item = toItemRaw(m)
        if (item != null && item.videoFileId != 0) {
            knownItems[item.videoFileId] = item
        }
        return item
    }

    private fun toItemRaw(m: TdApi.Message): MediaItem? {
        val c = m.content
        return when (c) {
            is TdApi.MessageVideo -> MediaItem(
                messageId = m.id,
                isVideo = true,
                caption = shownName(c.caption?.text ?: ""),
                number = numberIn(c.caption?.text ?: ""),
                date = m.date,
                sizeBytes = sizeOf(c.video?.video),
                durationSec = c.video?.duration ?: 0,
                canBeSaved = m.canBeSaved,
                videoFileId = c.video?.video?.id ?: 0,
                photoFileId = 0,
                miniThumbnail = c.video?.minithumbnail?.data,
                thumbnailFileId = c.video?.thumbnail?.file?.id ?: 0,
                uniqueId = c.video?.video?.remote?.uniqueId ?: ""
            )
            is TdApi.MessagePhoto -> {
                val sizes = c.photo?.sizes
                val best = sizes?.maxByOrNull { it.width.toLong() * it.height.toLong() }
                val small = sizes?.minByOrNull { it.width.toLong() * it.height.toLong() }
                MediaItem(
                    messageId = m.id,
                    isVideo = false,
                    caption = c.caption?.text ?: "",
                    date = m.date,
                    sizeBytes = sizeOf(best?.photo),
                    durationSec = 0,
                    canBeSaved = m.canBeSaved,
                    videoFileId = 0,
                    photoFileId = best?.photo?.id ?: 0,
                    miniThumbnail = c.photo?.minithumbnail?.data,
                    thumbnailFileId = small?.photo?.id ?: 0
                )
            }
            else -> null
        }
    }

    private fun numberIn(caption: String): EpisodeBadge? {
        val p = CaptionParser.parse(caption) ?: return null
        if (p.episode == null) return null
        return EpisodeBadge(p.season, p.episode, p.absolute)
    }

    /** Viewers see only the show's name. The admin app also keeps the numbers, to tell videos apart. */
    private fun shownName(caption: String): String {
        val p = CaptionParser.parse(caption) ?: return caption
        if (!BuildConfig.APPLICATION_ID.endsWith(".admin")) return p.show
        val number = if (p.episode != null) "S" + p.season + " E" + p.episode else ""
        val quality = p.quality?.let { it.toString() + "p" } ?: ""
        val dub = if (p.isFanDub) "FanDub" else ""
        return listOf(p.show, number, quality, dub).filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun sizeOf(f: TdApi.File?): Long {
        if (f == null) return 0L
        return maxOf(f.size, f.expectedSize)
    }
}
