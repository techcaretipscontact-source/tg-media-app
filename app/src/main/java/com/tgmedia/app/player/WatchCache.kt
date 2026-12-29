package com.tgmedia.app.player

import android.content.Context
import com.tgmedia.app.downloads.DownloadEntry
import com.tgmedia.app.downloads.DownloadManager
import com.tgmedia.app.downloads.DownloadState
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import java.io.File

/** Removes the data kept from watching a video. Saved downloads are never touched. */
object WatchCache {
    private const val DELETE_AFTER_MS = 1_500L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // Videos that are on a player screen right now. Used on the main thread only.
    private val open = mutableMapOf<Int, Int>()

    fun opened(fileId: Int) {
        open[fileId] = (open[fileId] ?: 0) + 1
    }

    fun closed(fileId: Int) {
        val left = (open[fileId] ?: 1) - 1
        if (left > 0) open[fileId] = left else open.remove(fileId)
        scope.launch {
            // A short wait, so opening the same video again right away keeps its data.
            delay(DELETE_AFTER_MS)
            if (isInUse(fileId)) return@launch
            TelegramAuth.request(TdApi.GetFile(fileId)) { r ->
                if (r is TdApi.File) scope.launch { delete(r) }
            }
        }
    }

    private fun isInUse(fileId: Int): Boolean =
        fileId in open || DownloadManager.entries.value.any { it.fileId == fileId }

    private fun delete(file: TdApi.File) {
        if (isInUse(file.id)) return
        // The same video may be saved under an older file id, so compare its stable id and path too.
        val saved = DownloadManager.entries.value.any {
            (it.uniqueId.isNotEmpty() && it.uniqueId == file.remote?.uniqueId) ||
                (!file.local?.path.isNullOrEmpty() && it.localPath == file.local.path)
        }
        if (saved) return
        TelegramAuth.request(TdApi.CancelDownloadFile(file.id, false)) {
            TelegramAuth.request(TdApi.DeleteFile(file.id)) { }
        }
    }

    /**
     * Run once at app start, after the download list is loaded. Clears video data that was left
     * behind when the app was closed or crashed while watching, and data collected before.
     */
    fun sweepLeftovers(context: Context, entries: List<DownloadEntry>, startedAt: Long) {
        // If a finished download has no known path, we cannot tell which file is its own: delete nothing.
        if (entries.any { it.state == DownloadState.Done && it.localPath.isNullOrEmpty() }) return
        runCatching {
            val keep = entries.mapNotNull { it.localPath }.map { File(it).canonicalPath }.toSet()
            val root = File(context.filesDir, "tdfiles")
            val folders = mutableListOf("videos", "documents")
            // "temp" holds half-finished files, so leave it while any download is unfinished.
            if (entries.all { it.state == DownloadState.Done }) folders.add("temp")
            for (name in folders) {
                File(root, name).walkBottomUp()
                    .filter { it.isFile && it.name != ".nomedia" }
                    .filter { it.lastModified() < startedAt && it.canonicalPath !in keep }
                    .forEach { it.delete() }
            }
        }
    }
}
