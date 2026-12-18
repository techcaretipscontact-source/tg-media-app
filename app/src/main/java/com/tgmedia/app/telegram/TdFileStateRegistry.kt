package com.tgmedia.app.telegram

import org.drinkless.tdlib.TdApi

/**
 * Tracks the latest known TdApi.File for each fileId, and lets a blocking
 * reader thread wait until a requested byte range has been downloaded.
 * This is intentionally simple (synchronized + wait/notify) because the
 * reader runs on Media3's own loading thread, which is expected to block.
 */
object TdFileStateRegistry {
    private val lock = Object()
    private val files = HashMap<Int, TdApi.File>()

    fun update(file: TdApi.File) {
        synchronized(lock) {
            files[file.id] = file
            lock.notifyAll()
        }
    }

    fun current(fileId: Int): TdApi.File? {
        synchronized(lock) { return files[fileId] }
    }

    fun waitForPath(fileId: Int, timeoutMs: Long): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (true) {
                val path = files[fileId]?.local?.path
                if (!path.isNullOrEmpty()) return path
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) return null
                lock.wait(remaining)
            }
        }
    }

    /**
     * Like [waitForPath] but only returns once the download has actually finished, so a
     * half-downloaded file is never handed to a decoder (posters/thumbnails use this; streaming
     * playback keeps using [waitForPath] + [waitForBytes], which must see a path early).
     */
    fun waitForCompletedPath(fileId: Int, timeoutMs: Long): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (true) {
                val local = files[fileId]?.local
                if (local != null && local.isDownloadingCompleted && !local.path.isNullOrEmpty()) {
                    return local.path
                }
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) return null
                lock.wait(remaining)
            }
        }
    }

    /**
     * Waits until at least 1 byte is available starting at [position].
     * Returns how many contiguous bytes are available from [position], or -1 on timeout.
     */
    fun waitForBytes(fileId: Int, position: Long, timeoutMs: Long): Long {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (true) {
                val f = files[fileId]
                if (f != null) {
                    val local = f.local
                    if (local != null) {
                        if (local.isDownloadingCompleted) {
                            val size = if (f.size > 0) f.size.toLong() else f.expectedSize.toLong()
                            if (size <= 0) return Long.MAX_VALUE / 2
                            if (position < size) return size - position
                            return 0
                        }
                        val start = local.downloadOffset
                        val end = start + local.downloadedPrefixSize
                        if (position in start until end) {
                            return end - position
                        }
                    }
                }
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) return -1
                lock.wait(remaining)
            }
        }
    }
}
