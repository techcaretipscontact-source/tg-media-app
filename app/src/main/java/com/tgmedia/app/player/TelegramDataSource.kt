package com.tgmedia.app.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.tgmedia.app.telegram.TdFileStateRegistry
import com.tgmedia.app.telegram.TelegramAuth
import org.drinkless.tdlib.TdApi
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Experimental Media3 DataSource that reads directly from TDLib's local
 * download file while it is still being downloaded, instead of waiting
 * for the whole file. This is the part of the project that is NOT yet
 * proven reliable; the app also keeps the old "download fully, then
 * play" path as a fallback.
 */
class TelegramDataSource(
    private val fileId: Int,
    private val sizeHint: Long
) : BaseDataSource(true) {

    private var uri: Uri? = null
    private var raf: RandomAccessFile? = null
    private var readPosition: Long = 0
    private var bytesRemaining: Long = 0

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)

        readPosition = dataSpec.position

        TelegramAuth.request(TdApi.DownloadFile(fileId, 32, readPosition, 0, false)) { r ->
            if (r is TdApi.File) TdFileStateRegistry.update(r)
        }

        val path = TdFileStateRegistry.waitForPath(fileId, 20_000)
            ?: throw IOException("Telegram did not provide a local file path in time (fileId=$fileId)")

        val info = TdFileStateRegistry.current(fileId)
        val totalSize = when {
            sizeHint > 0 -> sizeHint
            info != null && info.size > 0 -> info.size.toLong()
            info != null && info.expectedSize > 0 -> info.expectedSize.toLong()
            else -> 0L
        }

        raf = RandomAccessFile(path, "r")

        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            totalSize > 0 -> totalSize - dataSpec.position
            else -> C.LENGTH_UNSET.toLong()
        }

        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val wanted = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(length.toLong(), bytesRemaining).toInt()
        }

        TelegramAuth.request(TdApi.DownloadFile(fileId, 32, readPosition, 0, false)) { r ->
            if (r is TdApi.File) TdFileStateRegistry.update(r)
        }

        val available = TdFileStateRegistry.waitForBytes(fileId, readPosition, 25_000)
        if (available <= 0) {
            throw IOException("Timed out waiting for Telegram to deliver data at offset $readPosition")
        }

        val toRead = minOf(wanted.toLong(), available).toInt()
        val f = raf ?: throw IOException("File is not open")
        f.seek(readPosition)
        val n = f.read(buffer, offset, toRead)
        if (n == -1) return C.RESULT_END_OF_INPUT

        readPosition += n
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try {
            raf?.close()
        } catch (_: IOException) {
        }
        raf = null
        transferEnded()
    }

    class Factory(private val fileId: Int, private val sizeHint: Long) : DataSource.Factory {
        override fun createDataSource(): DataSource = TelegramDataSource(fileId, sizeHint)
    }
}
