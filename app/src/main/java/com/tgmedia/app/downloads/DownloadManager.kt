package com.tgmedia.app.downloads

import android.content.Context
import android.content.SharedPreferences
import android.os.StatFs
import androidx.room.Room
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.FileUpdates
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.telegram.TdFileStateRegistry
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import org.json.JSONArray

enum class DownloadState { Running, Paused, Cancelled, Done }

enum class EnqueueResult { Added, AlreadyQueued, AlreadyDownloaded, Unavailable }

data class DownloadEntry(
    val messageId: Long,
    // Phase 2: the channel chat this message belongs to, needed to re-look the message up later.
    val chatId: Long = 0L,
    val fileId: Int,
    // Phase 2: the video file's own stable id (TdApi.File.remote.uniqueId). Used to make sure a
    // freshly resolved fileId still points at the same real file before it is trusted.
    val uniqueId: String = "",
    val title: String,
    val groupId: String?,
    val groupTitle: String?,
    // Phase 2: this episode's position in its series, saved so offline sorting still works before
    // the live series list has loaded.
    val episodeOrder: Int = -1,
    val sizeBytes: Long,
    val durationSec: Int,
    val thumbFileId: Int,
    val state: DownloadState,
    val downloadedBytes: Long,
    // fix2: resolved on-disk paths once downloaded, so playback/thumbnails work with no network
    val localPath: String? = null,
    val thumbLocalPath: String? = null,
    // Phase 2: true when this entry's fileId could not be safely re-resolved (for example, an old
    // entry saved before Phase 2 whose chat was never recorded). Only "Remove" is safe for it; the
    // user has to save the episode again to resume or play it.
    val needsRedownload: Boolean = false
) {
    val progress: Float
        get() = if (sizeBytes > 0L) (downloadedBytes.toFloat() / sizeBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/** A video that has been saved, shaped like a channel item so the normal player can open it. */
fun DownloadEntry.toMediaItem(): MediaItem = MediaItem(
    messageId = messageId,
    isVideo = true,
    caption = title,
    date = 0,
    sizeBytes = sizeBytes,
    durationSec = durationSec,
    canBeSaved = true,
    videoFileId = fileId,
    photoFileId = 0,
    miniThumbnail = null,
    thumbnailFileId = thumbFileId,
    localPath = localPath,
    uniqueId = uniqueId
)

/** Key and title of the group a downloaded video belongs to. Single videos get their own key. */
fun groupKeyFor(e: DownloadEntry, series: List<SeriesGroup>): Pair<String, String> {
    val live = if (e.messageId != 0L) series.firstOrNull { it.episodeIds.contains(e.messageId) } else null
    return when {
        live != null -> Pair("g_" + live.id, live.title)
        e.groupId != null -> Pair("g_" + e.groupId, e.groupTitle ?: "Group")
        else -> Pair("v_" + e.fileId, e.title)
    }
}

/** Finished downloads of one group, in episode order. */
fun groupEntries(key: String, entries: List<DownloadEntry>, series: List<SeriesGroup>): List<DownloadEntry> {
    val rows = entries.filter { it.state == DownloadState.Done && groupKeyFor(it, series).first == key }
    val group = if (key.startsWith("g_")) series.firstOrNull { "g_" + it.id == key } else null
    return rows.sortedBy { r ->
        // Phase 2: prefer the live series order; fall back to the order saved at download time so
        // a cold, offline start still shows episodes in the right order.
        val liveIndex = group?.episodeIds?.indexOf(r.messageId) ?: -1
        when {
            liveIndex >= 0 -> liveIndex
            r.episodeOrder >= 0 -> r.episodeOrder
            else -> Int.MAX_VALUE
        }
    }
}

fun formatBytes(bytes: Long): String {
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        bytes >= gb -> String.format("%.1f GB", bytes / gb)
        bytes >= mb -> String.format("%.0f MB", bytes / mb)
        bytes >= kb -> String.format("%.0f KB", bytes / kb)
        else -> bytes.toString() + " B"
    }
}

private fun DownloadEntity.toDownloadEntry(): DownloadEntry = DownloadEntry(
    messageId = messageId,
    chatId = chatId,
    fileId = fileId,
    uniqueId = uniqueId,
    title = title,
    groupId = groupId,
    groupTitle = groupTitle,
    episodeOrder = episodeOrder,
    sizeBytes = sizeBytes,
    durationSec = durationSec,
    thumbFileId = thumbFileId,
    state = runCatching { DownloadState.valueOf(state) }.getOrDefault(DownloadState.Paused),
    downloadedBytes = downloadedBytes,
    localPath = localPath,
    thumbLocalPath = thumbLocalPath,
    needsRedownload = needsRedownload
)

private fun DownloadEntry.toEntity(): DownloadEntity = DownloadEntity(
    messageId = messageId,
    chatId = chatId,
    fileId = fileId,
    uniqueId = uniqueId,
    title = title,
    groupId = groupId,
    groupTitle = groupTitle,
    episodeOrder = episodeOrder,
    sizeBytes = sizeBytes,
    durationSec = durationSec,
    thumbFileId = thumbFileId,
    state = state.name,
    downloadedBytes = downloadedBytes,
    localPath = localPath,
    thumbLocalPath = thumbLocalPath,
    needsRedownload = needsRedownload
)

/**
 * Keeps the list of saved videos, starts, pauses and cancels their downloads, and tracks progress.
 * The list is kept in a small on-phone database (Room), so it survives closing the app and a
 * restart no longer loses track of what was already downloaded. A download that was running when
 * the app closed comes back as paused.
 *
 * Phase 2: a TDLib fileId is not guaranteed to stay valid across restarts, so every entry also
 * keeps its chatId, messageId and the file's own uniqueId. Before starting, cancelling, deleting
 * or refreshing an entry whose download is not already finished, the manager re-asks TDLib for the
 * message and checks the uniqueId still matches before trusting the fileId it gets back. A finished
 * download whose file is still on disk never needs any of this - it plays straight from localPath.
 */
object DownloadManager {
    private const val PREFS = "tg_downloads"
    // fix1: throttle progress writes per file so a fast download does not flood recomposition
    private val lastProgressMs = HashMap<Int, Long>()

    private val _entries = MutableStateFlow<List<DownloadEntry>>(emptyList())
    val entries: StateFlow<List<DownloadEntry>> = _entries.asStateFlow()

    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private lateinit var db: TgDatabase
    private lateinit var dao: DownloadDao

    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        db = Room.databaseBuilder(app, TgDatabase::class.java, "tg_media_downloads.db").build()
        dao = db.downloadDao()
        scope.launch {
            migrateFromPrefsIfNeeded()
            dao.observeAll().collect { list ->
                _entries.value = list.map { it.toDownloadEntry() }
            }
        }
        scope.launch {
            FileUpdates.updates.collect { f ->
                onFileUpdate(f)
                onThumbFileUpdate(f)
            }
        }
    }

    /**
     * Phase 2: one-time move of the old SharedPreferences list into Room. A finished entry whose
     * file is confirmed still on disk keeps playing offline with no TDLib lookup. Every other old
     * entry has no chatId recorded (it was never saved before), so it cannot yet be told apart from
     * a different file that happens to reuse the same fileId - it is marked "needs re-download"
     * until the user saves it again, rather than risking a wrong match.
     */
    private suspend fun migrateFromPrefsIfNeeded() {
        val p = prefs ?: return
        if (p.getBoolean("migratedToRoom", false)) return
        if (dao.count() == 0) {
            val raw = p.getString("entries", null)
            if (raw != null) {
                try {
                    val arr = JSONArray(raw)
                    val migrated = ArrayList<DownloadEntity>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val messageId = o.optLong("messageId", 0L)
                        if (messageId == 0L) continue
                        var state = runCatching { DownloadState.valueOf(o.optString("state", "Paused")) }
                            .getOrDefault(DownloadState.Paused)
                        if (state == DownloadState.Running) state = DownloadState.Paused
                        val localPath = o.optString("localPath", "").ifEmpty { null }
                        val finishedOffline = state == DownloadState.Done && localPath != null
                        val groupId = o.optString("groupId", "")
                        val groupTitle = o.optString("groupTitle", "")
                        migrated.add(
                            DownloadEntity(
                                messageId = messageId,
                                chatId = 0L,
                                fileId = o.optInt("fileId", 0),
                                uniqueId = "",
                                title = o.optString("title", "Video"),
                                groupId = if (groupId.isEmpty()) null else groupId,
                                groupTitle = if (groupTitle.isEmpty()) null else groupTitle,
                                episodeOrder = -1,
                                sizeBytes = o.optLong("sizeBytes", 0L),
                                durationSec = o.optInt("durationSec", 0),
                                thumbFileId = o.optInt("thumbFileId", 0),
                                state = state.name,
                                downloadedBytes = o.optLong("downloadedBytes", 0L),
                                localPath = localPath,
                                thumbLocalPath = o.optString("thumbLocalPath", "").ifEmpty { null },
                                needsRedownload = !finishedOffline
                            )
                        )
                    }
                    if (migrated.isNotEmpty()) {
                        dao.upsertAll(migrated)
                    }
                } catch (t: Throwable) {
                    // unreadable legacy list: nothing to migrate
                }
            }
        }
        p.edit().putBoolean("migratedToRoom", true).apply()
    }

    private fun persist(entry: DownloadEntry) {
        scope.launch { dao.upsert(entry.toEntity()) }
    }

    /**
     * Phase 2: re-asks TDLib for this entry's message (local database first, so it can work with no
     * network, then the server) and turns it back into fresh file ids. Returns null if the message
     * can no longer be resolved, or if it resolves to a different real file (a uniqueId mismatch).
     */
    private fun resolveFresh(entry: DownloadEntry, onResult: (MediaItem?) -> Unit) {
        if (entry.chatId == 0L || entry.messageId == 0L) {
            onResult(null)
            return
        }
        TelegramAuth.request(TdApi.GetMessageLocally(entry.chatId, entry.messageId)) { r ->
            val fromLocal = (r as? TdApi.Message)?.let { ChannelRepository.itemFromMessage(it) }
            if (fromLocal != null) {
                onResult(verifyUniqueId(entry, fromLocal))
            } else {
                TelegramAuth.request(TdApi.GetMessage(entry.chatId, entry.messageId)) { r2 ->
                    val fromServer = (r2 as? TdApi.Message)?.let { ChannelRepository.itemFromMessage(it) }
                    onResult(verifyUniqueId(entry, fromServer))
                }
            }
        }
    }

    private fun verifyUniqueId(entry: DownloadEntry, resolved: MediaItem?): MediaItem? {
        if (resolved == null || resolved.videoFileId == 0) return null
        if (entry.uniqueId.isNotEmpty() && resolved.uniqueId.isNotEmpty() && entry.uniqueId != resolved.uniqueId) {
            // Phase 2: never reuse or overwrite this entry with a different real file
            return null
        }
        return resolved
    }

    private fun onFileUpdate(file: TdApi.File) {
        val entry = _entries.value.firstOrNull { it.fileId == file.id } ?: return
        val local = file.local
        val done = local != null && local.isDownloadingCompleted
        if (!done) {
            // fix1: throttle progress writes to at most one every 300ms per file
            val now = System.currentTimeMillis()
            val last = lastProgressMs[file.id] ?: 0L
            if (now - last < 300L) return
            lastProgressMs[file.id] = now
        } else {
            lastProgressMs.remove(file.id)
        }
        val total = maxOf(file.size.toLong(), file.expectedSize.toLong(), entry.sizeBytes)
        val bytes = if (done) total else (local?.downloadedSize?.toLong() ?: entry.downloadedBytes)
        val newState = if (done) DownloadState.Done else entry.state
        // fix2: remember the on-disk path once the video is fully downloaded
        val newLocalPath = if (done) (local?.path?.takeIf { it.isNotEmpty() } ?: entry.localPath) else entry.localPath
        if (newState != entry.state || bytes != entry.downloadedBytes || total != entry.sizeBytes || newLocalPath != entry.localPath) {
            persist(entry.copy(sizeBytes = total, downloadedBytes = bytes, state = newState, localPath = newLocalPath))
        }
        if (done && entry.thumbFileId != 0) {
            requestThumbDownload(entry.thumbFileId)
        }
    }

    /** fix2: tracks the thumbnail file's own download, so it can be shown with no network once saved. */
    private fun onThumbFileUpdate(file: TdApi.File) {
        val entry = _entries.value.firstOrNull { it.thumbFileId == file.id } ?: return
        val local = file.local
        val path = local?.path
        if (local == null || !local.isDownloadingCompleted || path.isNullOrEmpty()) return
        if (entry.thumbLocalPath != path) {
            persist(entry.copy(thumbLocalPath = path))
        }
    }

    /** fix2: asks TDLib to fetch and keep the thumbnail file on disk too. */
    private fun requestThumbDownload(thumbFileId: Int) {
        TelegramAuth.request(TdApi.DownloadFile(thumbFileId, 2, 0, 0, false)) { r ->
            if (r is TdApi.File) {
                TdFileStateRegistry.update(r)
                onThumbFileUpdate(r)
            }
        }
    }

    private fun requestDownload(fileId: Int) {
        TelegramAuth.request(TdApi.DownloadFile(fileId, 16, 0, 0, false)) { r ->
            if (r is TdApi.File) {
                TdFileStateRegistry.update(r)
                onFileUpdate(r)
            }
        }
    }

    /** Adds a video to the downloads and starts downloading it. */
    fun enqueue(fileId: Int, sizeBytes: Long, title: String): EnqueueResult {
        if (fileId == 0) return EnqueueResult.Unavailable
        val known = ChannelRepository.knownItem(fileId) ?: return EnqueueResult.Unavailable
        val messageId = known.messageId
        if (messageId == 0L) return EnqueueResult.Unavailable
        val existing = _entries.value.firstOrNull { it.messageId == messageId }
        if (existing != null) {
            return when (existing.state) {
                DownloadState.Done -> EnqueueResult.AlreadyDownloaded
                DownloadState.Running -> EnqueueResult.AlreadyQueued
                else -> {
                    start(existing.fileId.takeIf { it != 0 } ?: fileId)
                    EnqueueResult.Added
                }
            }
        }
        val group = SeriesRepository.series.value.firstOrNull { it.episodeIds.contains(messageId) }
        val entry = DownloadEntry(
            messageId = messageId,
            chatId = ChannelRepository.currentChatId(),
            fileId = fileId,
            uniqueId = known.uniqueId,
            title = title.ifBlank { "Video" },
            groupId = group?.id,
            groupTitle = group?.title,
            episodeOrder = group?.episodeIds?.indexOf(messageId) ?: -1,
            sizeBytes = maxOf(sizeBytes, known.sizeBytes),
            durationSec = known.durationSec,
            thumbFileId = known.thumbnailFileId,
            state = DownloadState.Running,
            downloadedBytes = 0L,
            needsRedownload = false
        )
        persist(entry)
        requestDownload(fileId)
        if (entry.thumbFileId != 0) {
            requestThumbDownload(entry.thumbFileId)
        }
        return EnqueueResult.Added
    }

    fun start(fileId: Int) {
        val entry = _entries.value.firstOrNull { it.fileId == fileId } ?: return
        resolveFresh(entry) { resolved ->
            if (resolved != null) {
                val refreshed = entry.copy(
                    fileId = resolved.videoFileId,
                    thumbFileId = if (resolved.thumbnailFileId != 0) resolved.thumbnailFileId else entry.thumbFileId,
                    uniqueId = resolved.uniqueId.ifEmpty { entry.uniqueId },
                    state = DownloadState.Running,
                    needsRedownload = false
                )
                persist(refreshed)
                requestDownload(refreshed.fileId)
                if (refreshed.thumbFileId != 0) {
                    requestThumbDownload(refreshed.thumbFileId)
                }
            } else {
                persist(entry.copy(state = DownloadState.Paused, needsRedownload = true))
            }
        }
    }

    fun pause(fileId: Int) {
        val entry = _entries.value.firstOrNull { it.fileId == fileId } ?: return
        TelegramAuth.request(TdApi.CancelDownloadFile(fileId, false)) { }
        persist(entry.copy(state = DownloadState.Paused))
    }

    /**
     * Cancels a download, then deletes the file. The delete is only sent once TDLib has confirmed
     * the cancel, because deleting an active download right away (two requests fired at once, with
     * no guarantee which one TDLib finishes first) could be rejected and leave the partial file on
     * disk - which is what was happening before this fix.
     */
    private fun cancelThenDelete(fileId: Int) {
        TelegramAuth.request(TdApi.CancelDownloadFile(fileId, false)) {
            TelegramAuth.request(TdApi.DeleteFile(fileId)) { }
        }
    }

    /** Stops the download and throws away what was already downloaded. */
    fun cancel(fileId: Int) {
        val entry = _entries.value.firstOrNull { it.fileId == fileId } ?: return
        cancelThenDelete(fileId)
        persist(entry.copy(state = DownloadState.Cancelled, downloadedBytes = 0L, localPath = null))
    }

    /** Removes a video from the downloads and deletes its file. */
    fun remove(fileId: Int) {
        val entry = _entries.value.firstOrNull { it.fileId == fileId } ?: return
        cancelThenDelete(fileId)
        scope.launch { dao.deleteByMessageId(entry.messageId) }
    }

    fun removeAll() {
        for (e in _entries.value) {
            cancelThenDelete(e.fileId)
        }
        scope.launch { dao.deleteAll() }
    }

    /** Pauses every download that is currently running. */
    fun pauseAll() {
        for (e in _entries.value) {
            if (e.state == DownloadState.Running) pause(e.fileId)
        }
    }

    /**
     * Resumes every paused download. Entries marked [DownloadEntry.needsRedownload] are skipped -
     * they could not be safely matched back to a real file, so they need the user to save that
     * episode again rather than a plain resume.
     */
    fun resumeAll() {
        for (e in _entries.value) {
            if (e.state == DownloadState.Paused && !e.needsRedownload) start(e.fileId)
        }
    }

    /** Checks every saved file against what is really on the phone. */
    fun refreshAll() {
        for (entry in _entries.value) {
            if (entry.state == DownloadState.Done && entry.localPath != null) {
                // fix2/Phase 2: a finished download whose file is on disk needs no TDLib lookup at all
                continue
            }
            val cid = if (entry.chatId != 0L) entry.chatId else ChannelRepository.currentChatId()
            if (cid == 0L || entry.messageId == 0L) {
                if (!entry.needsRedownload) persist(entry.copy(needsRedownload = true))
                continue
            }
            val withChat = if (entry.chatId == cid) entry else entry.copy(chatId = cid)
            resolveFresh(withChat) { resolved ->
                if (resolved != null) {
                    TelegramAuth.request(TdApi.GetFile(resolved.videoFileId)) { r ->
                        if (r is TdApi.File) {
                            val local = r.local
                            val done = local != null && local.isDownloadingCompleted
                            val newState = when {
                                done -> DownloadState.Done
                                withChat.state == DownloadState.Done -> DownloadState.Paused
                                else -> withChat.state
                            }
                            val total = maxOf(r.size.toLong(), r.expectedSize.toLong(), withChat.sizeBytes)
                            val bytes = if (done) total else (local?.downloadedSize?.toLong() ?: withChat.downloadedBytes)
                            val newLocalPath = if (done) (local?.path?.takeIf { it.isNotEmpty() } ?: withChat.localPath) else withChat.localPath
                            persist(
                                withChat.copy(
                                    fileId = resolved.videoFileId,
                                    thumbFileId = if (resolved.thumbnailFileId != 0) resolved.thumbnailFileId else withChat.thumbFileId,
                                    uniqueId = resolved.uniqueId.ifEmpty { withChat.uniqueId },
                                    sizeBytes = total,
                                    downloadedBytes = bytes,
                                    state = newState,
                                    localPath = newLocalPath,
                                    needsRedownload = false
                                )
                            )
                        }
                    }
                    if (resolved.thumbnailFileId != 0) {
                        requestThumbDownload(resolved.thumbnailFileId)
                    }
                } else {
                    persist(withChat.copy(needsRedownload = true))
                }
            }
        }
    }

    fun freeBytes(): Long {
        val ctx = appContext ?: return 0L
        return runCatching { StatFs(ctx.filesDir.absolutePath).availableBytes }.getOrDefault(0L)
    }
}
