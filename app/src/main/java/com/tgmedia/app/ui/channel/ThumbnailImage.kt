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
import org.drinkless.tdlib.TdApi

@Composable
fun ThumbnailImage(
    miniThumbnail: ByteArray?,
    thumbnailFileId: Int,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(thumbnailFileId) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(miniThumbnail, thumbnailFileId) {
        if (miniThumbnail != null && bitmap == null) {
            bitmap = runCatching {
                BitmapFactory.decodeByteArray(miniThumbnail, 0, miniThumbnail.size)
            }.getOrNull()
        }
        if (thumbnailFileId != 0) {
            TelegramAuth.request(TdApi.DownloadFile(thumbnailFileId, 1, 0, 0, false)) { r ->
                if (r is TdApi.File) TdFileStateRegistry.update(r)
            }
            val path = TdFileStateRegistry.waitForPath(thumbnailFileId, 15_000)
            if (path != null) {
                val full = runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
                if (full != null) bitmap = full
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
