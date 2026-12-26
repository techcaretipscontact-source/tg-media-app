package com.tgmedia.app.config

import com.tgmedia.app.ui.theme.LocalAppLook
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@Composable
fun AdminEditAction(messageId: Long, currentTitle: String) {
    val isAdmin by AdminChecker.isAdmin.collectAsState()
    if (!isAdmin) return

    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) {
        Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Edit")
    }
    if (open) {
        EditDialog(messageId = messageId, currentTitle = currentTitle, onDismiss = { open = false })
    }
}

@Composable
private fun EditDialog(messageId: Long, currentTitle: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var title by remember { mutableStateOf(currentTitle) }
    var pickedPath by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var clearThumb by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                error = null
                val path = withContext(Dispatchers.IO) { prepareImage(context, uri) }
                if (path != null) {
                    pickedPath = path
                    clearThumb = false
                    preview = withContext(Dispatchers.IO) {
                        val o = BitmapFactory.Options()
                        o.inSampleSize = 4
                        BitmapFactory.decodeFile(path, o)
                    }
                } else {
                    error = "Could not read the selected image."
                }
            }
        }
    }

    fun save() {
        val newTitle = title.trim()
        val path = pickedPath
        if (path == null && !clearThumb && newTitle == currentTitle.trim()) {
            onDismiss()
            return
        }
        saving = true
        error = null
        val done: (Boolean, String?) -> Unit = { ok, err ->
            scope.launch {
                saving = false
                if (ok) {
                    onDismiss()
                    MainScope().launch {
                        ConfigRepository.refresh()
                        delay(3000)
                        ConfigRepository.refresh()
                    }
                } else {
                    error = err ?: "Failed to save."
                }
            }
        }
        if (path != null) {
            ConfigRepository.submitPhotoOverride(messageId, newTitle, path, done)
        } else {
            ConfigRepository.submitTextOverride(messageId, newTitle, clearThumb, done)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Edit title and thumbnail") },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(onClick = { title = "" }, enabled = !saving) {
                    Text("Clear (use original title)")
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(LocalAppLook.current.scaled(8.dp)))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        val b = preview
                        if (b != null) {
                            Image(
                                bitmap = b.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(72.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        OutlinedButton(onClick = { picker.launch("image/*") }, enabled = !saving) {
                            Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Choose thumbnail")
                        }
                        if (pickedPath == null) {
                            Text(
                                "No new image selected",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
                TextButton(
                    onClick = {
                        clearThumb = true
                        pickedPath = null
                        preview = null
                    },
                    enabled = !saving
                ) {
                    Text(if (clearThumb) "Original thumbnail selected. Tap Save." else "Use original thumbnail")
                }
                val e = error
                if (e != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(e, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (saving) {
                    Spacer(Modifier.height(12.dp))
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { save() }, enabled = !saving) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        }
    )
}

internal fun prepareImage(context: Context, uri: Uri): String? {
    return try {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1280) sample *= 2

        val opts = BitmapFactory.Options()
        opts.inSampleSize = sample
        var bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null

        val rotation = runCatching {
            resolver.openInputStream(uri)?.use { s ->
                when (ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }
        }.getOrNull() ?: 0f
        if (rotation != 0f) {
            val m = Matrix()
            m.postRotate(rotation)
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        }

        val out = File(context.cacheDir, "thumb_" + System.currentTimeMillis() + ".jpg")
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        out.absolutePath
    } catch (t: Throwable) {
        null
    }
}
