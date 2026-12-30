package com.tgmedia.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.FileProvider
import com.tgmedia.app.BuildConfig
import com.tgmedia.app.downloads.DownloadManager
import com.tgmedia.app.player.DownloadController
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Update rule for the standard (user) app only. A post in the config channel (an APK sent as a
 * file with caption {"type":"update","vc":9,"vn":"0.9.0"}) starts a 3 day period, counted from the
 * date Telegram gave that post. After it, only the update itself can be downloaded.
 * This runs on the phone, so a skilled modder can still remove it.
 */
object UpdateManager {

    data class UpdateInfo(val versionCode: Int, val versionName: String, val postedAtSec: Long, val apkFileId: Int = 0, val notes: String = "")

    sealed class Status {
        object UpToDate : Status()
        data class Available(val info: UpdateInfo) : Status()
        data class Blocked(val info: UpdateInfo) : Status()
        object Tampered : Status()
    }

    private const val PREFS = "update_manager"
    private const val GRACE_SEC = 3L * 24 * 60 * 60
    private const val TICK_MS = 60_000L
    private const val TICKS_BETWEEN_CHECKS = 30

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var appContext: Context? = null
    private var myVersion = Int.MAX_VALUE
    private var lastElapsed = 0L
    private var dismissed = false
    @Volatile private var updateFileId = 0

    private val _status = MutableStateFlow<Status>(Status.UpToDate)
    val status: StateFlow<Status> = _status.asStateFlow()
    private val _progress = MutableStateFlow<Float?>(null)
    val downloadProgress: StateFlow<Float?> = _progress.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val downloadError: StateFlow<String?> = _error.asStateFlow()
    private val _ready = MutableStateFlow<File?>(null)
    val readyToInstall: StateFlow<File?> = _ready.asStateFlow()
    private var downloadJob: Job? = null
    @Volatile private var preparing = false
    private var watchdog: Job? = null
    private val _background = MutableStateFlow(false)
    /** True while the person chose to keep downloading behind the normal screens. */
    val inBackground: StateFlow<Boolean> = _background.asStateFlow()
    private val _sizeText = MutableStateFlow("")
    val sizeText: StateFlow<String> = _sizeText.asStateFlow()
    /** The installer opens by itself only once; after that the Install button is used. */
    var installerShown = false

    fun runInBackground() {
        _background.value = true
    }

    private fun mb(bytes: Long) = "%.1f MB".format(bytes / 1048576.0)

    /** Null if the downloaded file is a usable newer version of this app, otherwise what is wrong. */
    private fun problemWith(apk: File): String? {
        val app = appContext ?: return null
        val info = app.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
            ?: return "The downloaded file is not a valid app."
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
        return when {
            info.packageName != app.packageName -> "The posted file is for a different app."
            code <= myVersion -> "The posted file is not newer than your app."
            else -> null
        }
    }

    private val enabled: Boolean get() = BuildConfig.FLAVOR == "standard"

    /** Call before anything that talks to Telegram. Works without internet. */
    fun init(context: Context) {
        if (appContext != null || !enabled) return
        val app = context.applicationContext
        appContext = app
        if (!isGenuineSignature(app)) {
            _status.value = Status.Tampered
            return
        }
        myVersion = runCatching {
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
        }.getOrDefault(Int.MAX_VALUE)
        lastElapsed = SystemClock.elapsedRealtime()
        removeInstalledApk()
        evaluate()
        scope.launch {
            var ticks = 0
            while (true) {
                delay(TICK_MS)
                evaluate()
                if (++ticks % TICKS_BETWEEN_CHECKS == 0) check()
            }
        }
    }

    private fun isGenuineSignature(context: Context): Boolean {
        val expected = BuildConfig.RELEASE_CERT_SHA256.replace(":", "").trim().uppercase()
        if (expected.isEmpty()) return true // local build without the secret
        return runCatching {
            @Suppress("DEPRECATION")
            val signatures = if (Build.VERSION.SDK_INT >= 28) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners
            } else {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
            }
            val bytes = signatures!!.first().toByteArray()
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02X".format(it) } == expected
        }.getOrDefault(false)
    }

    /** While blocked, only what is needed to find and download the update may go to Telegram. */
    fun allows(f: TdApi.Function<*>): Boolean {
        val s = _status.value
        if (s !is Status.Blocked && s !is Status.Tampered) return true
        return when (f) {
            is TdApi.SearchPublicChat, is TdApi.SearchChatMessages, is TdApi.GetOption,
            is TdApi.GetFile, is TdApi.CancelDownloadFile, is TdApi.SetNetworkType -> true
            is TdApi.DownloadFile -> s is Status.Blocked && f.fileId == updateFileId
            is TdApi.DeleteFile -> s is Status.Blocked && f.fileId == updateFileId
            else -> false
        }
    }

    private fun apkFile(app: Context) = File(app.cacheDir, "update/tgmedia-update.apk")

    private fun versionOf(app: Context, apk: File): Int? {
        val info = app.packageManager.getPackageArchiveInfo(apk.absolutePath, 0) ?: return null
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
    }

    /** After an update is installed, its APK is not needed any more. */
    private fun removeInstalledApk() {
        val app = appContext ?: return
        val apk = apkFile(app)
        if (!apk.exists()) return
        val code = versionOf(app, apk)
        if (code == null || code <= myVersion) apk.delete()
    }

    private fun prefs() = appContext!!.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** A clock that only moves forward: turning the phone's date back does not rewind it. */
    @Synchronized
    private fun trustedNow(atLeastSec: Long = 0L): Long {
        val elapsed = SystemClock.elapsedRealtime()
        val passed = (elapsed - lastElapsed).coerceAtLeast(0L) / 1000
        if (passed > 0) lastElapsed = elapsed
        val now = maxOf(prefs().getLong("now", 0L) + passed, System.currentTimeMillis() / 1000, atLeastSec)
        prefs().edit().putLong("now", now).apply()
        return now
    }

    @Synchronized
    private fun evaluate() {
        if (appContext == null || _status.value is Status.Tampered) return
        val now = trustedNow()
        val p = prefs()
        val required = p.getInt("vc", 0)
        if (required <= myVersion) {
            _status.value = Status.UpToDate
            return
        }
        val info = UpdateInfo(required, p.getString("vn", "") ?: "", p.getLong("postedAt", now), updateFileId, p.getString("notes", "") ?: "")
        val wasBlocked = _status.value is Status.Blocked
        _status.value = when {
            now - info.postedAtSec >= GRACE_SEC -> Status.Blocked(info)
            dismissed -> Status.UpToDate
            else -> Status.Available(info)
        }
        if (!wasBlocked && _status.value is Status.Blocked) stopDownloads()
    }

    private fun stopDownloads() {
        scope.launch {
            DownloadManager.entries.value.forEach {
                TelegramAuth.request(TdApi.CancelDownloadFile(it.fileId, false)) { }
            }
        }
    }

    /** Reads the config channel. onDone(false) means it could not be reached. */
    fun check(onDone: (Boolean) -> Unit = {}) {
        val username = BuildConfig.TG_CONFIG_CHANNEL_USERNAME.trim().removePrefix("@")
        if (appContext == null || username.isEmpty() || _status.value is Status.Tampered) {
            onDone(false)
            return
        }
        TelegramAuth.request(TdApi.GetOption("unix_time")) { r ->
            if (r is TdApi.OptionValueInteger) trustedNow(r.value)
        }
        TelegramAuth.request(TdApi.SearchPublicChat(username)) { r ->
            if (r !is TdApi.Chat) {
                onDone(false)
                return@request
            }
            val query = TdApi.SearchChatMessages(
                r.id, null, "", null, 0L, 0, 100, TdApi.SearchMessagesFilterDocument()
            )
            TelegramAuth.request(query) { res ->
                if (res !is TdApi.FoundChatMessages) {
                    onDone(false)
                    return@request
                }
                save(res.messages.mapNotNull { parse(it) })
                onDone(true)
            }
        }
    }

    private fun parse(m: TdApi.Message): UpdateInfo? {
        val content = m.content as? TdApi.MessageDocument ?: return null
        return runCatching {
            // Caption: the {…} part first, then the "what's new" lines written by the admin.
            val caption = content.caption.text.trim()
            val end = caption.indexOf('}')
            if (!caption.startsWith("{") || end < 0) return null
            val obj = JSONObject(caption.substring(0, end + 1))
            val notes = caption.substring(end + 1).trim()
            if (obj.optString("type") != "update") return null
            UpdateInfo(obj.getInt("vc"), obj.optString("vn", ""), m.date.toLong(), content.document.document.id, notes)
        }.getOrNull()
    }

    private fun save(posts: List<UpdateInfo>) {
        val newer = posts.filter { it.versionCode > myVersion }
        val latest = newer.maxByOrNull { it.versionCode }
        if (latest == null) {
            prefs().edit().remove("vc").remove("vn").remove("postedAt").remove("notes").apply()
        } else {
            updateFileId = latest.apkFileId
            // Count from the first newer post, so posting again does not restart the 3 days.
            prefs().edit()
                .putInt("vc", latest.versionCode)
                .putString("vn", latest.versionName)
                .putString("notes", latest.notes)
                .putLong("postedAt", newer.minOf { it.postedAtSec })
                .apply()
        }
        evaluate()
    }

    fun remindLater() {
        dismissed = true
        evaluate()
    }

    fun downloadAndInstall() {
        if (_progress.value != null) return
        _error.value = null
        _progress.value = 0f
        preparing = false
        _sizeText.value = ""
        _ready.value = null
        installerShown = false
        // Already downloaded and still the newest one? Then there is nothing to download again.
        val app = appContext
        if (app != null) {
            val saved = apkFile(app)
            val wanted = prefs().getInt("vc", Int.MAX_VALUE)
            if (saved.exists() && (versionOf(app, saved) ?: 0) >= wanted && problemWith(saved) == null) {
                _progress.value = null
                _ready.value = saved
                return
            }
        }
        startWatchdog()
        // Ask the channel again first: file ids change between app starts.
        check { ok ->
            scope.launch {
                if (_progress.value == null) return@launch
                if (!ok || updateFileId == 0) {
                    _progress.value = null
                    _error.value = "Could not reach the update. Check your internet and try again."
                    return@launch
                }
                downloadJob?.cancel()
                preparing = false
                downloadJob = DownloadController.observe(updateFileId, scope) { f ->
                    if (f.local.isDownloadingCompleted) {
                        if (!preparing) {
                            preparing = true
                            prepare(f)
                        }
                    } else {
                        val total = maxOf(f.size.toLong(), f.expectedSize.toLong())
                        if (total > 0) {
                            _progress.value = (f.local.downloadedSize.toFloat() / total).coerceIn(0f, 1f)
                            _sizeText.value = mb(f.local.downloadedSize.toLong()) + " / " + mb(total)
                        }
                    }
                }
            }
        }
    }

    /** Stops an endless "Connecting…": after a minute without any new data, offer to try again. */
    private fun startWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch {
            var last = -1f
            var idle = 0
            while (_progress.value != null) {
                delay(5_000)
                val now = _progress.value ?: break
                idle = if (now == last && !preparing) idle + 1 else 0
                last = now
                if (idle >= 12) {
                    downloadJob?.cancel()
                    _progress.value = null
                    _error.value = "The download stopped. Check your internet and tap Update again."
                }
            }
        }
    }

    /**
     * Copies the downloaded file to a fixed place with a ".apk" name, checks the copy and only then
     * offers Install. A broken or missing download is thrown away so the next try starts fresh.
     */
    private fun prepare(f: TdApi.File) {
        val app = appContext ?: return
        scope.launch {
            val apk = apkFile(app)
            val problem = withContext(Dispatchers.IO) {
                runCatching {
                    val source = File(f.local.path)
                    if (!source.isFile || (f.size > 0 && source.length() != f.size.toLong())) {
                        "The download was incomplete. Tap Update again."
                    } else {
                        apk.parentFile?.mkdirs()
                        source.copyTo(apk, overwrite = true)
                        problemWith(apk)
                    }
                }.getOrElse { "Could not prepare the update: ${it.message}" }
            }
            _progress.value = null
            downloadJob?.cancel()
            // Keep one copy only: Telegram's own copy is removed either way.
            TelegramAuth.request(TdApi.DeleteFile(f.id)) { }
            if (problem == null) {
                _ready.value = apk
            } else {
                apk.delete()
                _error.value = problem
            }
        }
    }

    fun openInstaller(context: Context, apk: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", apk)
            context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }.onFailure {
            _ready.value = null
            _error.value = "Could not open the installer. Tap Update again."
        }
    }
}
