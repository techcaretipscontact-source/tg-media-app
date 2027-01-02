package com.tgmedia.app.ui.downloads

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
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
fun SavedThumb(entry: DownloadEntry?, watched: Float? = null, large: Boolean = false) {
    // Large is used for saved groups and their episodes.
    val width = if (large) 112.dp else 64.dp
    val height = if (large) 63.dp else 48.dp
    val path = entry?.let { DownloadThumbs.ownPath(it) }
    var bitmap by remember(path) { mutableStateOf(path?.let { TelegramImageLoader.cached(it) }) }
    LaunchedEffect(path) {
        if (path != null && bitmap == null) {
            bitmap = TelegramImageLoader.decodeLocalFile(path, 360)?.also { TelegramImageLoader.cachePut(path, it) }
        }
    }
    val look = LocalAppLook.current
    // The watch list has smaller corners, so the line under the picture reads clearly.
    val corner = if (watched == null) 8.dp else 4.dp
    Column {
        Box(
            modifier = Modifier
                .size(width = width, height = height)
                .alpha(if (watched == 1f) 0.65f else 1f)
                .clip(RoundedCornerShape(look.scaled(corner)))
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
        if (watched != null) {
            Spacer(Modifier.height(4.dp))
            // The empty track shows only once the video has been started.
            Box(
                modifier = Modifier
                    .size(width = width, height = 3.dp)
                    .background(if (watched > 0f) look.text.copy(alpha = 0.18f) else Color.Transparent)
            ) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(watched).background(look.accent))
            }
        }
    }
}
