package com.tgmedia.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tgmedia.app.telegram.TdFileStateRegistry
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi

private object PosterCache {
    val bitmaps = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    val gate = Semaphore(3)
}

private fun decodePosterFile(path: String, reqPx: Int): Bitmap? {
    val bounds = BitmapFactory.Options()
    bounds.inJustDecodeBounds = true
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
        while (bounds.outWidth / (sample * 2) >= reqPx && bounds.outHeight / (sample * 2) >= reqPx) {
            sample *= 2
        }
    }
    val opts = BitmapFactory.Options()
    opts.inSampleSize = sample
    return runCatching { BitmapFactory.decodeFile(path, opts) }.getOrNull()
}

private fun decodePosterBytes(bytes: ByteArray): Bitmap? =
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()

/**
 * A larger picture for hero banners, posters and cards. Shows the tiny preview first, then the
 * real image once it has been downloaded. The caller sets the size through the modifier.
 */
@Composable
fun PosterImage(
    miniThumbnail: ByteArray?,
    fileId: Int,
    modifier: Modifier = Modifier,
    targetPx: Int = 480,
    corner: Dp = 0.dp,
    contentScale: ContentScale = ContentScale.Crop,
    // fix2: when a downloaded entry already has the file on disk, show it with no TDLib/network call
    localPath: String? = null
) {
    val key = fileId.toString() + "@" + targetPx
    var bitmap by remember(key) { mutableStateOf<Bitmap?>(if (fileId != 0) PosterCache.bitmaps.get(key) else null) }
    var preview by remember(miniThumbnail) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(key, miniThumbnail, localPath) {
        if (bitmap != null) return@LaunchedEffect
        if (preview == null && miniThumbnail != null) {
            preview = withContext(Dispatchers.IO) { decodePosterBytes(miniThumbnail) }
        }
        if (localPath != null) {
            // fix2: have the on-disk path already, skip TDLib entirely
            val full = withContext(Dispatchers.IO) {
                if (File(localPath).exists()) decodePosterFile(localPath, targetPx) else null
            }
            if (full != null) {
                PosterCache.bitmaps.put(key, full)
                bitmap = full
                return@LaunchedEffect
            }
        }
        if (fileId != 0) {
            // fix1: thumbnail wait moved off the UI thread
            PosterCache.gate.withPermit {
                val path = withContext(Dispatchers.IO) {
                    TelegramAuth.request(TdApi.DownloadFile(fileId, 1, 0, 0, false)) { r ->
                        if (r is TdApi.File) TdFileStateRegistry.update(r)
                    }
                    TdFileStateRegistry.waitForPath(fileId, 15000)
                }
                if (path != null) {
                    val full = withContext(Dispatchers.IO) { decodePosterFile(path, targetPx) }
                    if (full != null) {
                        PosterCache.bitmaps.put(key, full)
                        bitmap = full
                    }
                }
            }
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(corner))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        val shown = bitmap ?: preview
        if (shown != null) {
            Image(
                bitmap = shown.asImageBitmap(),
                contentDescription = null,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/** A tile in a sideways list: shrinks and springs back, but never takes sideways drags. */
@Composable
fun Modifier.pressableTile(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    this.touchFeel(
        surface = Modifier,
        kind = TouchKind.Tile,
        glowKey = null,
        enabled = enabled,
        tap = onClick
    )
