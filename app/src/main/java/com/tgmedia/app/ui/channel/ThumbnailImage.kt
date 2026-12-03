package com.tgmedia.app.ui.channel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.tgmedia.app.telegram.TdFileStateRegistry
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi
import java.util.Collections

private const val THUMB_PX = 160

private object ThumbnailCache {
    private val bitmaps = Collections.synchronizedMap(LinkedHashMap<Int, Bitmap>())
    private val miniBitmaps = Collections.synchronizedMap(LinkedHashMap<Int, Bitmap>())
    private val requested = Collections.synchronizedSet(HashSet<Int>())
    val downloadGate = Semaphore(3)

    fun getFull(fileId: Int): Bitmap? = bitmaps[fileId]
    fun putFull(fileId: Int, b: Bitmap) { bitmaps[fileId] = b }

    fun getMini(key: Int): Bitmap? = miniBitmaps[key]
    fun putMini(key: Int, b: Bitmap) { miniBitmaps[key] = b }

    fun markRequested(fileId: Int): Boolean = requested.add(fileId)
}

private fun decodeSampledFromBytes(bytes: ByteArray, reqPx: Int): Bitmap? {
    val boundsOpts = BitmapFactory.Options()
    boundsOpts.inJustDecodeBounds = true
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
    boundsOpts.inSampleSize = calcSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, reqPx)
    boundsOpts.inJustDecodeBounds = false
    return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts) }.getOrNull()
}

private fun decodeSampledFromFile(path: String, reqPx: Int): Bitmap? {
    val boundsOpts = BitmapFactory.Options()
    boundsOpts.inJustDecodeBounds = true
    BitmapFactory.decodeFile(path, boundsOpts)
    boundsOpts.inSampleSize = calcSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, reqPx)
    boundsOpts.inJustDecodeBounds = false
    return runCatching { BitmapFactory.decodeFile(path, boundsOpts) }.getOrNull()
}

private fun calcSampleSize(width: Int, height: Int, reqPx: Int): Int {
    var inSampleSize = 1
    if (width <= 0 || height <= 0) return inSampleSize
    var halfW = width / 2
    var halfH = height / 2
    while (halfW / inSampleSize >= reqPx && halfH / inSampleSize >= reqPx) {
        inSampleSize *= 2
    }
    return inSampleSize
}

@Composable
fun ThumbnailImage(
    miniThumbnail: ByteArray?,
    thumbnailFileId: Int,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(thumbnailFileId) {
        mutableStateOf(ThumbnailCache.getFull(thumbnailFileId))
    }

    LaunchedEffect(miniThumbnail, thumbnailFileId) {
        if (bitmap != null) return@LaunchedEffect

        if (miniThumbnail != null) {
            val miniKey = miniThumbnail.contentHashCode()
            val cachedMini = ThumbnailCache.getMini(miniKey)
            if (cachedMini != null) {
                bitmap = cachedMini
            } else {
                val decoded = withContext(Dispatchers.IO) {
                    decodeSampledFromBytes(miniThumbnail, THUMB_PX)
                }
                if (decoded != null) {
                    ThumbnailCache.putMini(miniKey, decoded)
                    if (bitmap == null) bitmap = decoded
                }
            }
        }

        if (thumbnailFileId != 0 && ThumbnailCache.markRequested(thumbnailFileId)) {
            ThumbnailCache.downloadGate.withPermit {
                TelegramAuth.request(TdApi.DownloadFile(thumbnailFileId, 1, 0, 0, false)) { r ->
                    if (r is TdApi.File) TdFileStateRegistry.update(r)
                }
                val path = TdFileStateRegistry.waitForPath(thumbnailFileId, 15000)
                if (path != null) {
                    val full = withContext(Dispatchers.IO) {
                        decodeSampledFromFile(path, THUMB_PX)
                    }
                    if (full != null) {
                        ThumbnailCache.putFull(thumbnailFileId, full)
                        bitmap = full
                    }
                }
            }
        }
    }

    Box(
        modifier = modifier
            .size(64.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        val b = bitmap
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(64.dp)
            )
        }
    }
}
