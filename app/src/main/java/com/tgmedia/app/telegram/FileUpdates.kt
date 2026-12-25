package com.tgmedia.app.telegram

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.drinkless.tdlib.TdApi

object FileUpdates {
    private val _updates = MutableSharedFlow<TdApi.File>(replay = 0, extraBufferCapacity = Int.MAX_VALUE)
    val updates: SharedFlow<TdApi.File> = _updates

    fun emit(file: TdApi.File) {
        _updates.tryEmit(file)
    }
}
