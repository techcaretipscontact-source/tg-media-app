package com.tgmedia.app.telegram

import android.content.Context
import android.os.Build
import com.tgmedia.app.BuildConfig
import com.tgmedia.app.downloads.DownloadManager
import com.tgmedia.app.player.PlaybackPositionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File

sealed interface AuthState {
    data object Starting : AuthState
    data object WaitPhone : AuthState
    /** [canResend]: Telegram offers another way to send the code, after [waitSec] seconds. */
    data class WaitCode(val sentTo: String, val canResend: Boolean, val waitSec: Int, val seq: Int) : AuthState
    data class WaitPassword(val hint: String) : AuthState
    data object Ready : AuthState
    data object LoggingOut : AuthState
    data class Unsupported(val name: String) : AuthState
    data class Failed(val message: String) : AuthState
}

object TelegramAuth {
    private val _state = MutableStateFlow<AuthState>(AuthState.Starting)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private var client: Client? = null
    private var started = false
    // Makes every new code screen different, so the resend countdown starts again.
    private var codeSeq = 0
    private lateinit var appContext: Context

    @Synchronized
    fun start(context: Context) {
        if (started) return
        started = true
        appContext = context.applicationContext
        createClient()
    }

    private fun createClient() {
        try {
            // TDLib writes very detailed logs unless told otherwise, which slows downloads.
            // 1 keeps errors only.
            runCatching { Client.execute(TdApi.SetLogVerbosityLevel(1)) }
            client = Client.create(
                Client.ResultHandler { obj -> onUpdate(obj) },
                Client.ExceptionHandler { e -> fail(e) },
                Client.ExceptionHandler { e -> fail(e) }
            )
        } catch (t: Throwable) {
            _state.value = AuthState.Failed("TDLib could not start: " + t.message)
        }
    }

    private fun fail(e: Throwable) {
        _error.value = "Internal error: " + e.message
    }

    private fun onUpdate(obj: TdApi.Object) {
        when (obj) {
            is TdApi.UpdateAuthorizationState -> handleAuth(obj.authorizationState)
            is TdApi.UpdateFile -> {
                FileUpdates.emit(obj.file)
                TdFileStateRegistry.update(obj.file)
            }
            is TdApi.UpdateMessageSendSucceeded -> {
                SendTracker.finished(obj.message.chatId, obj.oldMessageId, null)
            }
            is TdApi.UpdateMessageSendFailed -> {
                SendTracker.finished(
                    obj.message.chatId,
                    obj.oldMessageId,
                    "Send failed: " + obj.error.message + " (" + obj.error.code + ")"
                )
            }
            else -> {}
        }
    }

    private fun handleAuth(s: TdApi.AuthorizationState) {
        when (s) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> sendParameters()
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                _error.value = null
                _state.value = AuthState.WaitPhone
            }
            is TdApi.AuthorizationStateWaitCode -> {
                _error.value = null
                val info = s.codeInfo
                _state.value = AuthState.WaitCode(
                    sentTo = when (info?.type) {
                        is TdApi.AuthenticationCodeTypeTelegramMessage ->
                            "Open Telegram on a device where you are logged in. The code is there."
                        is TdApi.AuthenticationCodeTypeSms -> "Check your SMS for the code."
                        is TdApi.AuthenticationCodeTypeCall -> "You will get a phone call that tells you the code."
                        else -> "Enter the code Telegram sent you."
                    },
                    canResend = info?.nextType != null,
                    waitSec = info?.timeout ?: 0,
                    seq = ++codeSeq
                )
            }
            is TdApi.AuthorizationStateWaitPassword -> {
                _error.value = null
                _state.value = AuthState.WaitPassword(s.passwordHint ?: "")
            }
            is TdApi.AuthorizationStateReady -> {
                _error.value = null
                _state.value = AuthState.Ready
            }
            is TdApi.AuthorizationStateLoggingOut -> {
                _state.value = AuthState.LoggingOut
            }
            is TdApi.AuthorizationStateClosed -> {
                client = null
                _state.value = AuthState.Starting
                Thread { createClient() }.start()
            }
            else -> _state.value = AuthState.Unsupported(s.javaClass.simpleName)
        }
    }

    private fun sendParameters() {
        if (BuildConfig.TG_API_ID == 0 || BuildConfig.TG_API_HASH.isEmpty()) {
            _state.value = AuthState.Failed("API ID / API Hash missing in this build")
            return
        }
        val params = TdApi.SetTdlibParameters(
            false,
            File(appContext.filesDir, "tdlib").absolutePath,
            File(appContext.filesDir, "tdfiles").absolutePath,
            ByteArray(0),
            true,
            true,
            true,
            false,
            BuildConfig.TG_API_ID,
            BuildConfig.TG_API_HASH,
            "en",
            Build.MODEL,
            Build.VERSION.RELEASE,
            "0.5.0"
        )
        send(params)
    }

    private fun send(f: TdApi.Function<*>) {
        client?.send(f, Client.ResultHandler { r ->
            if (r is TdApi.Error) {
                _error.value = friendly(r)
            }
        })
    }

    fun request(f: TdApi.Function<*>, onResult: (TdApi.Object?) -> Unit) {
        val c = client
        // A blocked (outdated) app may only fetch its update.
        if (c == null || !com.tgmedia.app.update.UpdateManager.allows(f)) {
            onResult(null)
            return
        }
        c.send(f, Client.ResultHandler { r -> onResult(r) })
    }

    private fun friendly(e: TdApi.Error): String {
        val m = e.message ?: ""
        return when {
            m.contains("PHONE_NUMBER_INVALID") -> "Invalid phone number. Use country code, e.g. +91..."
            m.contains("PHONE_CODE_INVALID") -> "Wrong code. Please try again."
            m.contains("PHONE_CODE_EXPIRED") -> "Code expired. Please request a new one."
            m.contains("PASSWORD_HASH_INVALID") -> "Wrong two-step verification password."
            m.contains("FLOOD_WAIT") || e.code == 429 -> "Too many attempts. Wait a while and try again. ($m)"
            else -> m + " (" + e.code + ")"
        }
    }

    fun submitPhone(phone: String) {
        _error.value = null
        send(TdApi.SetAuthenticationPhoneNumber(phone, null))
    }

    fun submitCode(code: String) {
        _error.value = null
        send(TdApi.CheckAuthenticationCode(code))
    }

    fun resendCode() {
        _error.value = null
        send(TdApi.ResendAuthenticationCode())
    }

    fun submitPassword(password: String) {
        _error.value = null
        send(TdApi.CheckAuthenticationPassword(password))
    }

    fun logout() {
        _error.value = null
        ChannelRepository.reset()
        // Phase 3: a saved download, its playback position or thumbnail belongs to this login's
        // session, so clear all of it rather than leaving stale entries behind for the next login.
        DownloadManager.clearForLogout()
        PlaybackPositionStore.clearAll()
        send(TdApi.LogOut())
    }
}
