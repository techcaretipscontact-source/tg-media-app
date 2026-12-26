package com.tgmedia.app.ui.components

import androidx.compose.runtime.SideEffect
import android.graphics.Bitmap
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
import java.io.File

/**
 * A larger picture for hero banners, posters and cards. Shows the tiny preview first, then the
 * real image once it has been downloaded. The caller sets the size through the modifier.
 *
 * Phase 1: all loading/caching now lives in [TelegramImageLoader]; this Composable only decides
 * what to show.
 */
@Composable
fun PosterImage(
    miniThumbnail: ByteArray?,
    fileId: Int,
    modifier: Modifier = Modifier,
    targetPx: Int = 480,
    corner: Dp = 0.dp,
    contentScale: ContentScale = ContentScale.Crop,
    // set for a downloaded entry that already has the file on disk, so it shows with no TDLib/network call
    localPath: String? = null,
    // Reports height divided by width of the picture, once one is shown.
    onShape: ((Float) -> Unit)? = null
) {
    val key = TelegramImageLoader.keyFor(fileId, targetPx)
    var bitmap by remember(key) { mutableStateOf<Bitmap?>(if (fileId != 0) TelegramImageLoader.cached(key) else null) }
    var preview by remember(miniThumbnail) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(key, miniThumbnail, localPath) {
        if (bitmap != null) return@LaunchedEffect
        if (preview == null && miniThumbnail != null) {
            preview = TelegramImageLoader.preview(miniThumbnail)
        }
        if (localPath != null) {
            // already have the on-disk path, skip TDLib entirely
            val full = if (File(localPath).exists()) TelegramImageLoader.decodeLocalFile(localPath, targetPx) else null
            if (full != null) {
                TelegramImageLoader.cachePut(key, full)
                bitmap = full
                return@LaunchedEffect
            }
        }
        if (fileId != 0) {
            val full = TelegramImageLoader.full(fileId, targetPx, priority = 1)
            if (full != null) {
                bitmap = full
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
            if (onShape != null && shown.width > 0) {
                SideEffect { onShape(shown.height.toFloat() / shown.width.toFloat()) }
            }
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
        enabled = enabled,
        tap = onClick
    )
