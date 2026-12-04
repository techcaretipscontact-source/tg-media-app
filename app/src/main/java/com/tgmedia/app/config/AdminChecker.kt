package com.tgmedia.app.config

import com.tgmedia.app.BuildConfig
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.TdApi

object AdminChecker {
    private val _isAdmin = MutableStateFlow(false)
    val isAdmin: StateFlow<Boolean> = _isAdmin.asStateFlow()

    fun check() {
        val adminId = BuildConfig.TG_ADMIN_USER_ID
        if (adminId == 0L) {
            _isAdmin.value = false
            return
        }
        TelegramAuth.request(TdApi.GetMe()) { r ->
            _isAdmin.value = (r is TdApi.User && r.id == adminId)
        }
    }
}
