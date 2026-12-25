package com.tgmedia.app.downloads

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.TdApi
import java.io.File

/**
 * Every saved episode keeps its own copy of its picture, named after its message id. Telegram's
 * file numbers change after a restart, so they must never decide which picture belongs to whom.
 */
object DownloadThumbs {
    private const val FOLDER = "dl_thumbs"

    fun fileFor(context: Context, messageId: Long): File =
        File(File(context.filesDir, FOLDER), "$messageId.jpg")

    /** The saved picture's path, only if it is one of our own copies. */
    fun ownPath(entry: DownloadEntry): String? =
        entry.thumbLocalPath?.takeIf {
            it.endsWith("/$FOLDER/${entry.messageId}.jpg") && File(it).exists()
        }

    fun delete(context: Context, messageId: Long) {
        fileFor(context, messageId).delete()
    }

    /** Makes the copy: from Telegram first, else a frame of the downloaded video. */
    suspend fun create(context: Context, entry: DownloadEntry): String? {
        val target = fileFor(context, entry.messageId)
        target.parentFile?.mkdirs()
        val temp = File(target.path + ".tmp")
        val made = fromTelegram(entry, temp) || fromVideo(entry, temp)
        return if (made && temp.renameTo(target)) target.path else null
    }

    private suspend fun fromTelegram(entry: DownloadEntry, out: File): Boolean {
        val chatId = if (entry.chatId != 0L) entry.chatId else ChannelRepository.currentChatId()
        if (chatId == 0L) return false
        val message = ask(TdApi.GetMessage(chatId, entry.messageId)) as? TdApi.Message ?: return false
        val item = ChannelRepository.itemFromMessage(message) ?: return false
        if (entry.uniqueId.isNotEmpty() && item.uniqueId.isNotEmpty() && entry.uniqueId != item.uniqueId) {
            return false
        }
        // The admin's own picture wins over Telegram's.
        val custom = ConfigRepository.overrides.value[entry.messageId]?.thumbnailFileId ?: 0
        val id = if (custom != 0) custom else item.thumbnailFileId
        if (id == 0) return false
        val file = ask(TdApi.DownloadFile(id, 2, 0, 0, true)) as? TdApi.File ?: return false
        val path = file.local?.path
        if (file.local?.isDownloadingCompleted != true || path.isNullOrEmpty()) return false
        return runCatching { File(path).copyTo(out, overwrite = true) }.isSuccess
    }

    private fun fromVideo(entry: DownloadEntry, out: File): Boolean {
        val path = entry.localPath ?: return false
        if (entry.state != DownloadState.Done || !File(path).exists()) return false
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(path)
            val frame = reader.getFrameAtTime(5_000_000L) ?: return false
            val width = 480
            val height = (frame.height * width / frame.width).coerceAtLeast(1)
            val small = Bitmap.createScaledBitmap(frame, width, height, true)
            out.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        } catch (t: Throwable) {
            false
        } finally {
            runCatching { reader.release() }
        }
    }

    private suspend fun ask(request: TdApi.Function<*>): TdApi.Object? {
        val answer = CompletableDeferred<TdApi.Object?>()
        TelegramAuth.request(request) { answer.complete(it) }
        return withTimeoutOrNull(20_000L) { answer.await() }
    }
}
