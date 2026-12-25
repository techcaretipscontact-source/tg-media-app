package com.tgmedia.app.telegram

import com.tgmedia.app.BuildConfig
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
    val uniqueId: String = ""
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
            s.items.filter { it.isVideo && it.videoFileId != 0 && !com.tgmedia.app.series.QualityStore.isCopy(it.messageId) }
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
                is TdApi.Chat -> checkMembership(gen, r)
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

    private fun checkMembership(gen: Int, chat: TdApi.Chat) {
        TelegramAuth.request(TdApi.GetMe()) { u ->
            if (gen != generation) return@request
            if (u !is TdApi.User) {
                _state.value = ChannelState.Failed("Could not read your Telegram profile")
                return@request
            }
            val sender = TdApi.MessageSenderUser(u.id)
            TelegramAuth.request(TdApi.GetChatMember(chat.id, sender)) { r ->
                if (gen != generation) return@request
                when (r) {
                    is TdApi.ChatMember -> {
                        if (isMember(r.status)) {
                            chatId = chat.id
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
                        } else {
                            _state.value = ChannelState.NotMember
                        }
                    }
                    is TdApi.Error -> {
                        _state.value = if (r.code == 400) {
                            ChannelState.NotMember
                        } else {
                            ChannelState.Failed((r.message ?: "") + " (" + r.code + ")")
                        }
                    }
                    else -> _state.value = ChannelState.Failed("Could not reach Telegram. Check your connection and tap Refresh.")
                }
            }
        }
    }

    private fun isMember(s: TdApi.ChatMemberStatus): Boolean {
        return when (s) {
            is TdApi.ChatMemberStatusMember -> true
            is TdApi.ChatMemberStatusAdministrator -> true
            is TdApi.ChatMemberStatusCreator -> s.isMember
            is TdApi.ChatMemberStatusRestricted -> s.isMember
            else -> false
        }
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
        val cid = chatId
        if (cid == 0L || ids.isEmpty()) {
            onDone(emptyList())
            return
        }
        val byId = HashMap<Long, MediaItem>()
        fetchWithRetries(cid, ids.distinct(), byId, attempt = 0) {
            onDone(ids.mapNotNull { byId[it] })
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
                caption = c.caption?.text ?: "",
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

    private fun sizeOf(f: TdApi.File?): Long {
        if (f == null) return 0L
        return maxOf(f.size, f.expectedSize)
    }
}
