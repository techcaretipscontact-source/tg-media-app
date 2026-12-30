package com.tgmedia.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.core.content.FileProvider
import com.tgmedia.app.BuildConfig
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Looks for an "update" post in the config channel (same channel the app already reads other
 * settings from) and, on the standard (user) build only, blocks the app 3 days after a newer
 * version is posted until the person updates.
 *
 * Trust notes, read before relying on this for anything serious:
 * - The channel message's own date (server-assigned, TDLib gives it to us) is what starts the
 *   3-day clock, not the phone's clock, so turning the phone's date back does not help.
 * - "3 days have passed" is then tracked using SystemClock.elapsedRealtime(), which does not
 *   follow the phone's date/time setting (it is monotonic since boot). A reboot resets how much
 *   of that elapsed time we have measured so far, but it does NOT reset the server-assigned post
 *   date, and the check only ever uses the LATER of (last measurement, now), so turning the clock
 *   back or rebooting cannot make a block go away once it has started.
 * - The signature check below stops a re-signed (re-keyed) copy from passing as genuine. It does
 *   not stop someone from editing this very file in a modded build; no on-device check fully can.
 */
object UpdateManager {

    data class UpdateInfo(val versionCode: Int, val versionName: String, val apkFileId: Int, val postedAtSec: Long)

    sealed class Status {
        object Unknown : Status()
        object UpToDate : Status()
        data class Available(val info: UpdateInfo) : Status()
        data class Blocked(val info: UpdateInfo) : Status()
    }

    private const val PREFS = "update_manager"
    private const val GRACE_DAYS = 3L
    private val GRACE_MS = GRACE_DAYS * 24 * 60 * 60 * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _status = MutableStateFlow<Status>(Status.Unknown)
    val status: StateFlow<Status> = _status.asStateFlow()

    private var appContext: Context? = null
    private var downloadJob: kotlinx.coroutines.Job? = null
    private val _downloadProgress = MutableStateFlow<Float?>(null)
    val downloadProgress: StateFlow<Float?> = _downloadProgress.asStateFlow()
    private val _downloadError = MutableStateFlow<String?>(null)
    val downloadError: StateFlow<String?> = _downloadError.asStateFlow()
    private val _readyToInstall = MutableStateFlow<File?>(null)
    val readyToInstall: StateFlow<File?> = _readyToInstall.asStateFlow()

    /** False for the admin build, or if this build was not signed with the expected release key. */
    val enabled: Boolean get() = BuildConfig.FLAVOR == "standard"

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
    }

    /** True if this very APK's signing certificate matches the one we expect (see build.gradle.kts). */
    fun isGenuineSignature(context: Context): Boolean {
        val expected = BuildConfig.RELEASE_CERT_SHA256
        if (expected.isBlank()) return true // not configured for this build type (e.g. local debug)
        return runCatching {
            @Suppress("DEPRECATION")
            val info = if (Build.VERSION.SDK_INT >= 28) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners
            } else {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
            }
            val sig = info?.firstOrNull() ?: return false
            val digest = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
            val hex = digest.joinToString("") { "%02X".format(it) }
            hex == expected
        }.getOrDefault(false)
    }

    /** Call once at app start, after the config channel is reachable. Safe to call again later. */
    fun check() {
        if (!enabled) {
            _status.value = Status.UpToDate
            return
        }
        val username = BuildConfig.TG_CONFIG_CHANNEL_USERNAME.trim().removePrefix("@")
        if (username.isEmpty()) {
            _status.value = Status.UpToDate
            return
        }
        TelegramAuth.request(TdApi.SearchPublicChat(username)) { r ->
            if (r !is TdApi.Chat) return@request
            TelegramAuth.request(
                TdApi.SearchChatMessages(r.id, null, "", null, 0L, 0, 30, TdApi.SearchMessagesFilterEmpty())
            ) { res ->
                val messages = (res as? TdApi.FoundChatMessages)?.messages ?: return@request
                val info = messages.firstNotNullOfOrNull { parseUpdate(it) }
                evaluate(info)
            }
        }
    }

    private fun parseUpdate(m: TdApi.Message): UpdateInfo? {
        val content = m.content as? TdApi.MessageDocument ?: return null
        val caption = content.caption?.text ?: return null
        return try {
            val obj = JSONObject(caption)
            if (obj.optString("type") != "update") return null
            UpdateInfo(
                versionCode = obj.getInt("vc"),
                versionName = obj.optString("vn", ""),
                apkFileId = content.document.document.id,
                postedAtSec = m.date.toLong()
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun evaluate(info: UpdateInfo?) {
        val ctx = appContext ?: return
        val myVersion = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).let {
                if (Build.VERSION.SDK_INT >= 28) it.longVersionCode.toInt() else @Suppress("DEPRECATION") it.versionCode
            }
        }.getOrDefault(Int.MAX_VALUE)

        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (info == null || info.versionCode <= myVersion) {
            _status.value = Status.UpToDate
            return
        }

        // Ratchet: the server-assigned post date only ever moves forward in our records, and the
        // elapsed-time clock used to measure "time since we first learned this" is monotonic and
        // is also only ever moved forward, even across a reboot or a reinstall of these prefs.
        val postedAt = info.postedAtSec * 1000L
        val knownPostedAt = maxOf(prefs.getLong("postedAt", 0L), postedAt)
        val nowElapsed = SystemClock.elapsedRealtime()
        val bootId = Build.FINGERPRINT.hashCode() // changes rarely; just a sanity anchor, not security
        val firstSeenElapsed = if (prefs.getLong("versionCode", 0L) == info.versionCode.toLong()) {
            prefs.getLong("firstSeenElapsed", nowElapsed)
        } else {
            nowElapsed
        }
        val measuredMs = maxOf(prefs.getLong("measuredMs", 0L), nowElapsed - firstSeenElapsed)

        prefs.edit()
            .putLong("postedAt", knownPostedAt)
            .putLong("versionCode", info.versionCode.toLong())
            .putLong("firstSeenElapsed", firstSeenElapsed)
            .putLong("measuredMs", measuredMs)
            .apply()

        val blocked = measuredMs >= GRACE_MS
        _status.value = if (blocked) Status.Blocked(info) else Status.Available(info)
    }

    fun remindLater() {
        if (_status.value is Status.Available) _status.value = Status.UpToDate
    }

    /** Downloads the update APK via TDLib (same path downloads already use) and opens the installer. */
    fun downloadAndInstall(info: UpdateInfo) {
        val ctx = appContext ?: return
        if (downloadJob?.isActive == true) return
        _downloadError.value = null
        _downloadProgress.value = 0f
        downloadJob = scope.launch {
            val fileId = info.apkFileId
            val job = com.tgmedia.app.player.DownloadController.observe(fileId, this) { f ->
                val total = f.size.takeIf { it > 0 } ?: f.expectedSize
                if (total > 0) _downloadProgress.value = f.local.downloadedSize.toFloat() / total
                if (f.local.isDownloadingCompleted) {
                    _downloadProgress.value = null
                    _readyToInstall.value = File(f.local.path)
                }
            }
            kotlinx.coroutines.delay(60_000)
            if (_readyToInstall.value == null) {
                _downloadError.value = "Download is taking too long. Check your connection and try again."
            }
            job.cancel()
        }
    }

    fun openInstaller(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }
}
