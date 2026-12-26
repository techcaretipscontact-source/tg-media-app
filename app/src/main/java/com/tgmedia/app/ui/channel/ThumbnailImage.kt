package com.tgmedia.app.ui.channel

import com.tgmedia.app.ui.theme.LocalAppLook
import android.graphics.Bitmap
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
import com.tgmedia.app.ui.components.TelegramImageLoader

private const val THUMB_PX = 160

/**
 * A small, fixed 64dp thumbnail (channel/admin video lists). Shows the tiny preview first, then
 * the real image once it has been downloaded.
 *
 * Phase 1: loading/caching now lives in [TelegramImageLoader] (shared with [com.tgmedia.app.ui.components.PosterImage]);
 * this Composable only decides what to show. A failed or cancelled load is not remembered as
 * "already tried", so leaving and reopening this screen (or any later recomposition) retries it.
 */
@Composable
fun ThumbnailImage(
    miniThumbnail: ByteArray?,
    thumbnailFileId: Int,
    modifier: Modifier = Modifier
) {
    val key = TelegramImageLoader.keyFor(thumbnailFileId, THUMB_PX)
    var bitmap by remember(key) {
        mutableStateOf<Bitmap?>(if (thumbnailFileId != 0) TelegramImageLoader.cached(key) else null)
    }
    var preview by remember(miniThumbnail) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(key, miniThumbnail) {
        if (bitmap != null) return@LaunchedEffect
        if (preview == null && miniThumbnail != null) {
            preview = TelegramImageLoader.preview(miniThumbnail)
        }
        if (thumbnailFileId != 0) {
            val full = TelegramImageLoader.full(thumbnailFileId, THUMB_PX, priority = 1)
            if (full != null) {
                bitmap = full
            }
        }
    }

    Box(
        modifier = modifier
            .size(64.dp)
            .clip(RoundedCornerShape(LocalAppLook.current.scaled(8.dp)))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        val shown = bitmap ?: preview
        if (shown != null) {
            Image(
                bitmap = shown.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(64.dp)
            )
        }
    }
}
