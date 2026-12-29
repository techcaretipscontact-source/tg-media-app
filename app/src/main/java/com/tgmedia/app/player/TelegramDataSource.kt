package com.tgmedia.app.player

import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.tgmedia.app.telegram.TdFileStateRegistry
import com.tgmedia.app.telegram.TelegramAuth
import org.drinkless.tdlib.TdApi
import java.io.IOException
import java.io.RandomAccessFile

class TelegramDataSource(
    private val fileId: Int,
    private val sizeHint: Long
) : BaseDataSource(true) {

    private var uri: Uri? = null
    private var raf: RandomAccessFile? = null
    private var readPosition: Long = 0
    private var bytesRemaining: Long = 0
    private var lastRequestAt: Long = 0

    companion object {
        private const val OPEN_TIMEOUT_MS = 8_000L
        private const val READ_TIMEOUT_MS = 8_000L
        // While data is already on disk, ask TDLib again only this often.
        private const val REQUEST_EVERY_MS = 1_000L
        private const val LOW_DATA_REQUEST_EVERY_MS = 200L
        private const val LOW_DATA_BYTES = 1024L * 1024L
    }

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)

        readPosition = dataSpec.position

        requestDownload()

        val path = TdFileStateRegistry.waitForPath(fileId, OPEN_TIMEOUT_MS)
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

        // Look at what is already there first (timeout 0 = do not wait).
        var available = TdFileStateRegistry.waitForBytes(fileId, readPosition, 0L)
        if (available < 0) {
            requestDownload()
            available = TdFileStateRegistry.waitForBytes(fileId, readPosition, READ_TIMEOUT_MS)
        } else {
            // Data is there. Still nudge TDLib now and then, so the download does not stay stopped.
            val every = if (available < LOW_DATA_BYTES) LOW_DATA_REQUEST_EVERY_MS else REQUEST_EVERY_MS
            if (SystemClock.elapsedRealtime() - lastRequestAt >= every) requestDownload()
        }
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

    private fun requestDownload() {
        lastRequestAt = SystemClock.elapsedRealtime()
        TelegramAuth.request(TdApi.DownloadFile(fileId, 32, readPosition, 0, false)) { r ->
            if (r is TdApi.File) TdFileStateRegistry.update(r)
        }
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
