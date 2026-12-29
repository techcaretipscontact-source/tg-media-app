package com.tgmedia.app.ui.components

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.tgmedia.app.telegram.TdFileStateRegistry
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi

/**
 * Phase 1: the one place that loads a picture (poster or thumbnail) from TDLib or from a file
 * already on disk. [PosterImage] and [ThumbnailImage] are thin Composables on top of this; all
 * caching, TDLib requests and decoding happen here so there is only one loader to get right.
 *
 * - [full] is a suspend function: nothing here ever blocks a calling thread.
 * - A failed or timed-out load is simply not cached, so the next call (e.g. after recomposition,
 *   or the next time the screen is shown) tries again - nothing is "marked requested" forever.
 * - Two callers asking for the same picture at the same time share one TDLib request/wait.
 * - Both bitmap caches are bounded (LruCache by byte size), so neither can grow without limit.
 */
object TelegramImageLoader {
    private val fullCache = object : LruCache<String, Bitmap>(
        // Room for the large hero pictures, so returning to Home does not decode them again.
        (Runtime.getRuntime().maxMemory() / 8).toInt().coerceAtLeast(24 * 1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val previewCache = object : LruCache<Int, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount
    }

    private val gate = Semaphore(5)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightLock = Any()
    private val inFlight = HashMap<String, Deferred<Bitmap?>>()

    /** Key used for the full-size cache; callers that already have a bitmap can check this first. */
    fun keyFor(fileId: Int, targetPx: Int): String = "$fileId@$targetPx"

    fun cached(key: String): Bitmap? = fullCache.get(key)

    /** Gives picture memory back when Android asks for it. Pictures are decoded again from disk later. */
    fun trimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            fullCache.evictAll()
            previewCache.evictAll()
        } else if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            fullCache.trimToSize(fullCache.size() / 2)
        }
    }

    fun cachePut(key: String, bitmap: Bitmap) {
        fullCache.put(key, bitmap)
    }

    /** Decodes and caches the tiny inline preview bytes TDLib sends with most messages. */
    suspend fun preview(bytes: ByteArray): Bitmap? {
        val previewKey = bytes.contentHashCode()
        previewCache.get(previewKey)?.let { return it }
        val decoded = withContext(Dispatchers.IO) { decodeSampledFromBytes(bytes, 160) }
        if (decoded != null) previewCache.put(previewKey, decoded)
        return decoded
    }

    /** Decodes a file already saved on disk (a finished download) straight away, no TDLib call. */
    suspend fun decodeLocalFile(path: String, targetPx: Int): Bitmap? =
        withContext(Dispatchers.IO) { decodeSampledFromFile(path, targetPx) }

    /**
     * Downloads (if needed) and decodes the full picture for [fileId], waiting only for a
     * *completed* download so a half-downloaded file is never decoded. Returns null on timeout,
     * TDLib error or a bad file - callers should just try again later (e.g. next recomposition).
     */
    suspend fun full(fileId: Int, targetPx: Int, priority: Int = 1): Bitmap? {
        if (fileId == 0) return null
        val key = keyFor(fileId, targetPx)
        fullCache.get(key)?.let { return it }

        val deferred = synchronized(inFlightLock) {
            inFlight.getOrPut(key) {
                scope.async { fetchAndDecode(fileId, key, targetPx, priority) }
            }
        }
        val result = try {
            deferred.await()
        } finally {
            synchronized(inFlightLock) {
                if (inFlight[key] === deferred) inFlight.remove(key)
            }
        }
        return result
    }

    private suspend fun fetchAndDecode(fileId: Int, key: String, targetPx: Int, priority: Int): Bitmap? =
        gate.withPermit {
            // another caller may have finished this exact request while we were waiting for the gate
            fullCache.get(key)?.let { return@withPermit it }
            TelegramAuth.request(TdApi.DownloadFile(fileId, priority, 0, 0, false)) { r ->
                if (r is TdApi.File) TdFileStateRegistry.update(r)
            }
            val path = TdFileStateRegistry.waitForCompletedPath(fileId, 15000) ?: return@withPermit null
            val bitmap = decodeSampledFromFile(path, targetPx) ?: return@withPermit null
            fullCache.put(key, bitmap)
            bitmap
        }

    private fun decodeSampledFromFile(path: String, reqPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        BitmapFactory.decodeFile(path, bounds)
        val opts = BitmapFactory.Options()
        opts.inSampleSize = calcSampleSize(bounds.outWidth, bounds.outHeight, reqPx)
        return runCatching { BitmapFactory.decodeFile(path, opts) }.getOrNull()
    }

    private fun decodeSampledFromBytes(bytes: ByteArray, reqPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val opts = BitmapFactory.Options()
        opts.inSampleSize = calcSampleSize(bounds.outWidth, bounds.outHeight, reqPx)
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
    }

    private fun calcSampleSize(width: Int, height: Int, reqPx: Int): Int {
        var sample = 1
        if (width <= 0 || height <= 0) return sample
        while (width / (sample * 2) >= reqPx && height / (sample * 2) >= reqPx) {
            sample *= 2
        }
        return sample
    }
}
