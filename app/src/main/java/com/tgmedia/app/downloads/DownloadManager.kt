package com.tgmedia.app.downloads

import android.content.Context
import android.content.SharedPreferences
import android.os.StatFs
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject

enum class DownloadState { Running, Paused, Cancelled, Done }

enum class EnqueueResult { Added, AlreadyQueued, AlreadyDownloaded, Unavailable }

data class DownloadEntry(
    val messageId: Long,
    val fileId: Int,
    val title: String,
    val groupId: String?,
    val groupTitle: String?,
    val sizeBytes: Long,
    val durationSec: Int,
    val thumbFileId: Int,
    val state: DownloadState,
    val downloadedBytes: Long,
    // fix2: resolved on-disk paths once downloaded, so playback/thumbnails work with no network
    val localPath: String? = null,
    val thumbLocalPath: String? = null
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
    localPath = localPath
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
    return if (group != null) {
        rows.sortedBy { r ->
            val i = group.episodeIds.indexOf(r.messageId)
            if (i < 0) Int.MAX_VALUE else i
        }
    } else {
        rows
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

/**
 * Keeps the list of saved videos, starts, pauses and cancels their downloads, and tracks progress.
 * The list is kept on the phone, so it survives closing the app. A download that was running when
 * the app closed comes back as paused.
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

    fun init(context: Context) {
        if (prefs != null) return
        val app = context.applicationContext
        appContext = app
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        load()
        scope.launch {
            FileUpdates.updates.collect { f ->
                onFileUpdate(f)
                onThumbFileUpdate(f)
            }
        }
    }

    private fun load() {
        val raw = prefs?.getString("entries", null) ?: return
        try {
            val arr = JSONArray(raw)
            val list = ArrayList<DownloadEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                var state = runCatching { DownloadState.valueOf(o.optString("state", "Paused")) }
                    .getOrDefault(DownloadState.Paused)
                if (state == DownloadState.Running) {
                    state = DownloadState.Paused
                }
                val groupId = o.optString("groupId", "")
                val groupTitle = o.optString("groupTitle", "")
                list.add(
                    DownloadEntry(
                        messageId = o.optLong("messageId", 0L),
                        fileId = o.optInt("fileId", 0),
                        title = o.optString("title", "Video"),
                        groupId = if (groupId.isEmpty()) null else groupId,
                        groupTitle = if (groupTitle.isEmpty()) null else groupTitle,
                        sizeBytes = o.optLong("sizeBytes", 0L),
                        durationSec = o.optInt("durationSec", 0),
                        thumbFileId = o.optInt("thumbFileId", 0),
                        state = state,
                        downloadedBytes = o.optLong("downloadedBytes", 0L),
                        localPath = o.optString("localPath", "").ifEmpty { null },
                        thumbLocalPath = o.optString("thumbLocalPath", "").ifEmpty { null }
                    )
                )
            }
            _entries.value = list
        } catch (t: Throwable) {
            // unreadable list: start empty
        }
    }

    private fun save() {
        val p = prefs ?: return
        val arr = JSONArray()
        for (e in _entries.value) {
            val o = JSONObject()
            o.put("messageId", e.messageId)
            o.put("fileId", e.fileId)
            o.put("title", e.title)
            o.put("groupId", e.groupId ?: "")
            o.put("groupTitle", e.groupTitle ?: "")
            o.put("sizeBytes", e.sizeBytes)
            o.put("durationSec", e.durationSec)
            o.put("thumbFileId", e.thumbFileId)
            o.put("state", e.state.name)
            o.put("downloadedBytes", e.downloadedBytes)
            o.put("localPath", e.localPath ?: "")
            o.put("thumbLocalPath", e.thumbLocalPath ?: "")
            arr.put(o)
        }
        p.edit().putString("entries", arr.toString()).apply()
    }

    private fun onFileUpdate(file: TdApi.File) {
        if (_entries.value.none { it.fileId == file.id }) return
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
        var stateChanged = false
        _entries.update { list ->
            list.map { e ->
                if (e.fileId != file.id) {
                    e
                } else {
                    val total = maxOf(file.size.toLong(), file.expectedSize.toLong(), e.sizeBytes)
                    val bytes = if (done) total else (local?.downloadedSize?.toLong() ?: e.downloadedBytes)
                    val newState = if (done) DownloadState.Done else e.state
                    if (newState != e.state) {
                        stateChanged = true
                    }
                    // fix2: remember the on-disk path once the video is fully downloaded
                    val newLocalPath = if (done) (local?.path?.takeIf { it.isNotEmpty() } ?: e.localPath) else e.localPath
                    e.copy(sizeBytes = total, downloadedBytes = bytes, state = newState, localPath = newLocalPath)
                }
            }
        }
        if (stateChanged) {
            save()
        }
        if (done) {
            val thumbId = _entries.value.firstOrNull { it.fileId == file.id }?.thumbFileId ?: 0
            if (thumbId != 0) requestThumbDownload(thumbId)
        }
    }

    /** fix2: tracks the thumbnail file's own download, so it can be shown with no network once saved. */
    private fun onThumbFileUpdate(file: TdApi.File) {
        if (_entries.value.none { it.thumbFileId == file.id }) return
        val local = file.local
        val path = local?.path
        if (local == null || !local.isDownloadingCompleted || path.isNullOrEmpty()) return
        var changed = false
        _entries.update { list ->
            list.map { e ->
                if (e.thumbFileId == file.id && e.thumbLocalPath != path) {
                    changed = true
                    e.copy(thumbLocalPath = path)
                } else {
                    e
                }
            }
        }
        if (changed) {
            save()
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

    private fun setState(fileId: Int, state: DownloadState, resetBytes: Boolean = false) {
        _entries.update { list ->
            list.map { e ->
                if (e.fileId != fileId) {
                    e
                } else if (resetBytes) {
                    e.copy(state = state, downloadedBytes = 0L)
                } else {
                    e.copy(state = state)
                }
            }
        }
        save()
    }

    /** Adds a video to the downloads and starts downloading it. */
    fun enqueue(fileId: Int, sizeBytes: Long, title: String): EnqueueResult {
        if (fileId == 0) return EnqueueResult.Unavailable
        val existing = _entries.value.firstOrNull { it.fileId == fileId }
        if (existing != null) {
            return when (existing.state) {
                DownloadState.Done -> EnqueueResult.AlreadyDownloaded
                DownloadState.Running -> EnqueueResult.AlreadyQueued
                else -> {
                    start(fileId)
                    EnqueueResult.Added
                }
            }
        }
        val known = ChannelRepository.knownItem(fileId)
        val messageId = known?.messageId ?: 0L
        val group = if (messageId != 0L) {
            SeriesRepository.series.value.firstOrNull { it.episodeIds.contains(messageId) }
        } else {
            null
        }
        val entry = DownloadEntry(
            messageId = messageId,
            fileId = fileId,
            title = title.ifBlank { "Video" },
            groupId = group?.id,
            groupTitle = group?.title,
            sizeBytes = maxOf(sizeBytes, known?.sizeBytes ?: 0L),
            durationSec = known?.durationSec ?: 0,
            thumbFileId = known?.thumbnailFileId ?: 0,
            state = DownloadState.Running,
            downloadedBytes = 0L
        )
        _entries.update { it + entry }
        save()
        requestDownload(fileId)
        if (entry.thumbFileId != 0) {
            requestThumbDownload(entry.thumbFileId)
        }
        return EnqueueResult.Added
    }

    fun start(fileId: Int) {
        setState(fileId, DownloadState.Running)
        requestDownload(fileId)
    }

    fun pause(fileId: Int) {
        setState(fileId, DownloadState.Paused)
        TelegramAuth.request(TdApi.CancelDownloadFile(fileId, false)) { }
    }

    /** Stops the download and throws away what was already downloaded. */
    fun cancel(fileId: Int) {
        TelegramAuth.request(TdApi.CancelDownloadFile(fileId, false)) { }
        TelegramAuth.request(TdApi.DeleteFile(fileId)) { }
        setState(fileId, DownloadState.Cancelled, resetBytes = true)
    }

    /** Removes a video from the downloads and deletes its file. */
    fun remove(fileId: Int) {
        TelegramAuth.request(TdApi.CancelDownloadFile(fileId, false)) { }
        TelegramAuth.request(TdApi.DeleteFile(fileId)) { }
        _entries.update { list -> list.filter { it.fileId != fileId } }
        save()
    }

    fun removeAll() {
        for (e in _entries.value) {
            TelegramAuth.request(TdApi.CancelDownloadFile(e.fileId, false)) { }
            TelegramAuth.request(TdApi.DeleteFile(e.fileId)) { }
        }
        _entries.value = emptyList()
        save()
    }

    /** Checks every saved file against what is really on the phone. */
    fun refreshAll() {
        for (entry in _entries.value) {
            val fileId = entry.fileId
            TelegramAuth.request(TdApi.GetFile(fileId)) { r ->
                if (r is TdApi.File) {
                    val local = r.local
                    val done = local != null && local.isDownloadingCompleted
                    _entries.update { list ->
                        list.map { e ->
                            if (e.fileId != fileId) {
                                e
                            } else {
                                val total = maxOf(r.size.toLong(), r.expectedSize.toLong(), e.sizeBytes)
                                val newState = when {
                                    done -> DownloadState.Done
                                    e.state == DownloadState.Done -> DownloadState.Paused
                                    else -> e.state
                                }
                                val bytes = if (done) total else (local?.downloadedSize?.toLong() ?: 0L)
                                // fix2: pick up the on-disk path once it is confirmed downloaded
                                val newLocalPath = if (done) (local?.path?.takeIf { it.isNotEmpty() } ?: e.localPath) else e.localPath
                                e.copy(sizeBytes = total, downloadedBytes = bytes, state = newState, localPath = newLocalPath)
                            }
                        }
                    }
                    save()
                }
            }
            if (entry.thumbFileId != 0) {
                requestThumbDownload(entry.thumbFileId)
            }
        }
    }

    fun freeBytes(): Long {
        val ctx = appContext ?: return 0L
        return runCatching { StatFs(ctx.filesDir.absolutePath).availableBytes }.getOrDefault(0L)
    }
}
