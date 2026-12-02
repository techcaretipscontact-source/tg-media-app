package com.tgmedia.app.player

import com.tgmedia.app.telegram.FileUpdates
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import org.drinkless.tdlib.TdApi

object DownloadController {

    fun observe(fileId: Int, scope: CoroutineScope, priority: Int = 32, onUpdate: (TdApi.File) -> Unit): Job {
        val job = FileUpdates.updates
            .filter { it.id == fileId }
            .onEach { onUpdate(it) }
            .launchIn(scope)

        TelegramAuth.request(TdApi.DownloadFile(fileId, priority, 0, 0, false)) { r ->
            if (r is TdApi.File) onUpdate(r)
        }
        return job
    }

    fun cancel(fileId: Int) {
        TelegramAuth.request(TdApi.CancelDownloadFile(fileId, false)) { }
    }
}
