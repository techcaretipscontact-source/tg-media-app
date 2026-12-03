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
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi
import java.util.Collections

/** Simple in-memory cache so scrolling back doesn't redownload/redecode the same thumbnail. */
private object ThumbnailCache {
    private val bitmaps = Collections.synchronizedMap(LinkedHashMap<Int, Bitmap>())
    private val miniBitmaps = Collections.synchronizedMap(LinkedHashMap<Int, Bitmap>())
    private val requested = Collections.synchronizedSet(HashSet<Int>())

    fun getFull(fileId: Int): Bitmap? = bitmaps[fileId]
    fun putFull(fileId: Int, b: Bitmap) { bitmaps[fileId] = b }

    fun getMini(key: Int): Bitmap? = miniBitmaps[key]
    fun putMini(key: Int, b: Bitmap) { miniBitmaps[key] = b }

    fun markRequested(fileId: Int): Boolean = requested.add(fileId)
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
                    runCatching { BitmapFactory.decodeByteArray(miniThumbnail, 0, miniThumbnail.size) }.getOrNull()
                }
                if (decoded != null) {
                    ThumbnailCache.putMini(miniKey, decoded)
                    if (bitmap == null) bitmap = decoded
                }
            }
        }

        if (thumbnailFileId != 0 && ThumbnailCache.markRequested(thumbnailFileId)) {
            TelegramAuth.request(TdApi.DownloadFile(thumbnailFileId, 1, 0, 0, false)) { r ->
                if (r is TdApi.File) TdFileStateRegistry.update(r)
            }
            val path = TdFileStateRegistry.waitForPath(thumbnailFileId, 15_000)
            if (path != null) {
                val full = withContext(Dispatchers.IO) {
                    runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
                }
                if (full != null) {
                    ThumbnailCache.putFull(thumbnailFileId, full)
                    bitmap = full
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
