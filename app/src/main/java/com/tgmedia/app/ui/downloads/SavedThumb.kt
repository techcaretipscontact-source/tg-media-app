package com.tgmedia.app.ui.downloads

import com.tgmedia.app.ui.theme.LocalAppLook
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import com.tgmedia.app.downloads.DownloadEntry
import com.tgmedia.app.downloads.DownloadThumbs
import com.tgmedia.app.ui.components.TelegramImageLoader

/** The picture of one saved episode, read only from that episode's own file. */
@Composable
fun SavedThumb(entry: DownloadEntry?) {
    val path = entry?.let { DownloadThumbs.ownPath(it) }
    var bitmap by remember(path) { mutableStateOf(path?.let { TelegramImageLoader.cached(it) }) }
    LaunchedEffect(path) {
        if (path != null && bitmap == null) {
            bitmap = TelegramImageLoader.decodeLocalFile(path, 240)?.also { TelegramImageLoader.cachePut(path, it) }
        }
    }
    Box(
        modifier = Modifier
            .size(width = 64.dp, height = 48.dp)
            .clip(RoundedCornerShape(LocalAppLook.current.scaled(8.dp)))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
