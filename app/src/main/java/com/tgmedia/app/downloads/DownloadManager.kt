package com.tgmedia.app.downloads

import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.telegram.AuthState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.StatFs
import androidx.room.Room
import com.tgmedia.app.series.QualityStore
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.FileUpdates
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.telegram.TdFileStateRegistry
import com.tgmedia.app.telegram.TelegramAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.TdApi
import java.io.File
import org.json.JSONArray

// Phase 3: Queued (waiting for a download slot) and Failed (the download request itself errored,
// see DownloadEntry.failReason) were added alongside the original four states.
enum class DownloadState { Running, Paused, Cancelled, Done, Queued, Failed }

enum class EnqueueResult { Added, AlreadyQueued, AlreadyDownloaded, Unavailable, NotEnoughSpace }

data class DownloadEntry(
    val messageId: Long,
    // Phase 2: the channel chat this message belongs to, needed to re-look the message up later.
    val chatId: Long = 0L,
    val fileId: Int,
    // Phase 2: the video file's own stable id (TdApi.File.remote.uniqueId). Used to make sure a
    // freshly resolved fileId still points at the same real file before it is trusted.
    val uniqueId: String = "",
    val title: String,
    val groupId: String?,
    val groupTitle: String?,
    // Phase 2: this episode's position in its series, saved so offline sorting still works before
    // the live series list has loaded.
    val episodeOrder: Int = -1,
    val sizeBytes: Long,
    val durationSec: Int,
    val thumbFileId: Int,
    val state: DownloadState,
    val downloadedBytes: Long,
    // fix2: resolved on-disk paths once downloaded, so playback/thumbnails work with no network
    val localPath: String? = null,
    val thumbLocalPath: String? = null,
    // Phase 2: true when this entry's fileId could not be safely re-resolved (for example, an old
    // entry saved before Phase 2 whose chat was never recorded). Only "Remove" is safe for it; the
    // user has to save the episode again to resume or play it.
    val needsRedownload: Boolean = false,
    // Phase 3: why a Failed download failed, shown on the card instead of a frozen progress bar.
    val failReason: String? = null,
    // The post that was downloaded is messageId. For a quality copy, mainId is the main video.
    val mainId: Long = 0L,
    val quality: String? = null
) {
    /** The video this download is, whatever its quality: used for name, number, group and resume. */
    val videoId: Long
        get() = if (mainId != 0L && mainId != messageId) mainId else QualityStore.mainOf(messageId)

    val progress: Float
        get() = if (sizeBytes > 0L) (downloadedBytes.toFloat() / sizeBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/** A video that has been saved, shaped like a channel item so the normal player can open it. */
fun DownloadEntry.toMediaItem(): MediaItem = MediaItem(
    messageId = videoId,
    isVideo = true,
    caption = title,
    date = 0,
    sizeBytes = sizeBytes,
    durationSec = durationSec,
    canBeSaved = true,
    videoFileId = fileId,
    photoFileId = 0,
    miniThumbnail = null,
    thumbnailFileId = thumbFileId,
    localPath = localPath,
    uniqueId = uniqueId
)

/** Key and title of the group a downloaded video belongs to. Single videos get their own key. */
fun groupKeyFor(e: DownloadEntry, series: List<SeriesGroup>): Pair<String, String> {
    val live = if (e.videoId != 0L) series.firstOrNull { it.episodeIds.contains(e.videoId) } else null
    return when {
        live != null -> Pair("g_" + live.id, live.title)
        e.groupId != null -> Pair("g_" + e.groupId, e.groupTitle ?: "Group")
        else -> Pair("v_" + e.messageId, e.title)
    }
}

/** Finished downloads of one group, in episode order. */
fun groupEntries(key: String, entries: List<DownloadEntry>, series: List<SeriesGroup>): List<DownloadEntry> {
    val rows = entries.filter { it.state == DownloadState.Done && groupKeyFor(it, series).first == key }
    val group = if (key.startsWith("g_")) series.firstOrNull { "g_" + it.id == key } else null
    // Phase 3: prefer the live, admin-curated episode order; then the order saved at download time;
    // and only as a last resort, the order the episodes were posted in (ascending messageId), so a
    // tie never falls back to an arbitrary order.
    fun rank(r: DownloadEntry): Int {
        val liveIndex = group?.episodeIds?.indexOf(r.videoId) ?: -1
        if (liveIndex >= 0) return liveIndex
        if (r.episodeOrder >= 0) return r.episodeOrder
        return Int.MAX_VALUE
    }
    return rows.sortedWith(compareBy({ rank(it) }, { it.messageId }))
}

fun formatBytes(bytes: Long): String {
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        bytes >= gb -> String.format("%.1f GB", bytes / gb)
        bytes >= mb -> String.format("%.0f MB", bytes / mb)
        bytes >= kb -> String.format("%.0f KB", bytes / kb)
        else -> bytes.toString() + " B"
    }
}

private fun DownloadEntity.toDownloadEntry(): DownloadEntry = DownloadEntry(
    messageId = messageId,
    chatId = chatId,
    fileId = fileId,
    uniqueId = uniqueId,
    title = title,
    groupId = groupId,
    groupTitle = groupTitle,
    episodeOrder = episodeOrder,
    sizeBytes = sizeBytes,
    durationSec = durationSec,
    thumbFileId = thumbFileId,
    state = runCatching { DownloadState.valueOf(state) }.getOrDefault(DownloadState.Paused),
    downloadedBytes = downloadedBytes,
    localPath = localPath,
    thumbLocalPath = thumbLocalPath,
    needsRedownload = needsRedownload,
    failReason = failReason,
    mainId = mainId,
    quality = quality
)

private fun DownloadEntry.toEntity(): DownloadEntity = DownloadEntity(
    messageId = messageId,
    chatId = chatId,
    fileId = fileId,
    uniqueId = uniqueId,
    title = title,
    groupId = groupId,
    groupTitle = groupTitle,
    episodeOrder = episodeOrder,
    sizeBytes = sizeBytes,
    durationSec = durationSec,
    thumbFileId = thumbFileId,
    state = state.name,
    downloadedBytes = downloadedBytes,
    localPath = localPath,
    thumbLocalPath = thumbLocalPath,
    needsRedownload = needsRedownload,
    failReason = failReason,
    mainId = mainId,
    quality = quality
)

/**
 * Keeps the list of saved videos, starts, pauses and cancels their downloads, and tracks progress.
 * The list is kept in a small on-phone database (Room), so it survives closing the app and a
 * restart no longer loses track of what was already downloaded.
 *
 * Phase 2: a TDLib fileId is not guaranteed to stay valid across restarts, so every entry also
 * keeps its chatId, messageId and the file's own uniqueId. Before starting, cancelling, deleting
 * or refreshing an entry whose download is not already finished, the manager re-asks TDLib for the
 * message and checks the uniqueId still matches before trusting the fileId it gets back. A finished
 * download whose file is still on disk never needs any of this - it plays straight from localPath.
 *
 * Phase 3: at most [MAX_ACTIVE] downloads run at once; the rest sit as Queued and are promoted
 * automatically as a slot frees up. A download that was running (not paused by the user) when the
 * app last closed resumes by itself the next time the app opens, instead of looking stuck.
 */
object DownloadManager {
    private const val PREFS = "tg_downloads"
    private const val MAX_ACTIVE = 1
    // Phase 3: leave this much free space beyond a new download's own size before allowing it.
    private const val SPACE_MARGIN_BYTES = 100L * 1024 * 1024

    // fix1: throttle progress writes per file so a fast download does not flood recomposition
    private val lastProgressMs = HashMap<Int, Long>()

    private val _entries = MutableStateFlow<List<DownloadEntry>>(emptyList())
    val entries: StateFlow<List<DownloadEntry>> = _entries.asStateFlow()

    // Phase 4: "Wi-Fi only" - persisted in the same prefs file as the old (now-migrated) entry list.
    private val _wifiOnly = MutableStateFlow(false)
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null
    private var connectivityManager: ConnectivityManager? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Database writes run one at a time, in the order they were made.
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    // How often running downloads are checked directly with Telegram.
    private const val CHECK_EVERY_MS = 5_000L
    private const val IDLE_CHECK_EVERY_MS = 60_000L

    private fun DownloadEntry.isActive(): Boolean =
        state == DownloadState.Running || state == DownloadState.Queued

    private lateinit var db: TgDatabase
    private lateinit var dao: DownloadDao
    private var startupHandled = false

    // Phase 4: whenever the allowed network is lost (Wi-Fi only is on and Wi-Fi drops) every
    // Running entry is cancelled and moved back to Queued, instead of Paused, so it starts
    // itself again - with no action from the user - the moment Wi-Fi comes back.
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            onNetworkMaybeChanged()
        }

        override fun onLost(network: Network) {
            onNetworkMaybeChanged()
        }

        override fun onAvailable(network: Network) {
            onNetworkMaybeChanged()
        }
    }

    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _wifiOnly.value = prefs?.getBoolean("wifiOnly", false) ?: false
        db = Room.databaseBuilder(app, TgDatabase::class.java, "tg_media_downloads.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            .build()
        dao = db.downloadDao()
        val startedAt = System.currentTimeMillis()
        scope.launch {
            migrateFromPrefsIfNeeded()
            // Read once. After this the list in memory is the truth, so an older database row
            // can never turn a finished download back into a running one.
            val saved = dao.observeAll().first().map { it.toDownloadEntry() }
            synchronized(this@DownloadManager) {
                _entries.update { now ->
                    saved.filter { s -> now.none { it.messageId == s.messageId } } + now
                }
            }
            syncForegroundService()
            withContext(Dispatchers.IO) {
                com.tgmedia.app.player.WatchCache.sweepLeftovers(app, _entries.value, startedAt)
            }
            if (!startupHandled) {
                startupHandled = true
                autoResumeOnStartup(saved)
            }
            launch {
                for (write in writes) runCatching { write() }
            }
            while (true) {
                // With nothing running or queued, rest up to a minute; a new download wakes this at once.
                if (_entries.value.none { it.isActive() }) {
                    withTimeoutOrNull(IDLE_CHECK_EVERY_MS) {
                        _entries.first { list -> list.any { it.isActive() } }
                    }
                }
                delay(CHECK_EVERY_MS)
                checkRunning()
            }
        }
        scope.launch {
            FileUpdates.updates.collect { f ->
                onFileUpdate(f)
            }
        }
        connectivityManager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        runCatching {
            connectivityManager?.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build(),
                networkCallback
            )
        }
    }

    /** Phase 4: shows/updates or hides the download-progress notification to match the list. */
    private fun syncForegroundService() {
        appContext?.let { DownloadForegroundService.sync(it, _entries.value) }
    }

    /** Phase 4: true when the current network satisfies the Wi-Fi only setting (always true if it is off). */
    private fun networkAllowed(): Boolean {
        if (!_wifiOnly.value) return true
        val cm = connectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /** True while "Wi-Fi only" is holding the downloads back. */
    fun isWaitingForWifi(): Boolean = _wifiOnly.value && !networkAllowed()

    private fun onNetworkMaybeChanged() {
        if (networkAllowed()) {
            promoteQueued()
        } else if (_wifiOnly.value) {
            pauseForNetwork()
        }
    }

    /** Phase 4: cancels every Running download and re-queues it, without touching anything else. */
    private fun pauseForNetwork() {
        for (e in _entries.value) {
            if (e.state == DownloadState.Running) {
                TelegramAuth.request(TdApi.CancelDownloadFile(e.fileId, false)) { }
                persist(e.copy(state = DownloadState.Queued))
            }
        }
    }

    /** Settings toggle: when turned on, any download not on Wi-Fi is queued until Wi-Fi returns. */
    fun setWifiOnly(enabled: Boolean) {
        _wifiOnly.value = enabled
        prefs?.edit()?.putBoolean("wifiOnly", enabled)?.apply()
        if (enabled && !networkAllowed()) {
            pauseForNetwork()
        } else if (!enabled) {
            promoteQueued()
        }
    }

    /**
     * Phase 2: one-time move of the old SharedPreferences list into Room. A finished entry whose
     * file is confirmed still on disk keeps playing offline with no TDLib lookup. Every other old
     * entry has no chatId recorded (it was never saved before), so it cannot yet be told apart from
     * a different file that happens to reuse the same fileId - it is marked "needs re-download"
     * until the user saves it again, rather than risking a wrong match.
     */
    private suspend fun migrateFromPrefsIfNeeded() {
        val p = prefs ?: return
        if (p.getBoolean("migratedToRoom", false)) return
        if (dao.count() == 0) {
            val raw = p.getString("entries", null)
            if (raw != null) {
                try {
                    val arr = JSONArray(raw)
                    val migrated = ArrayList<DownloadEntity>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val messageId = o.optLong("messageId", 0L)
                        if (messageId == 0L) continue
                        var state = runCatching { DownloadState.valueOf(o.optString("state", "Paused")) }
                            .getOrDefault(DownloadState.Paused)
                        if (state == DownloadState.Running) state = DownloadState.Paused
                        val localPath = o.optString("localPath", "").ifEmpty { null }
                        val finishedOffline = state == DownloadState.Done && localPath != null
                        val groupId = o.optString("groupId", "")
                        val groupTitle = o.optString("groupTitle", "")
                        migrated.add(
                            DownloadEntity(
                                messageId = messageId,
                                chatId = 0L,
                                fileId = o.optInt("fileId", 0),
                                uniqueId = "",
                                title = o.optString("title", "Video"),
                                groupId = if (groupId.isEmpty()) null else groupId,
                                groupTitle = if (groupTitle.isEmpty()) null else groupTitle,
                                episodeOrder = -1,
                                sizeBytes = o.optLong("sizeBytes", 0L),
                                durationSec = o.optInt("durationSec", 0),
                                thumbFileId = o.optInt("thumbFileId", 0),
                                state = state.name,
                                downloadedBytes = o.optLong("downloadedBytes", 0L),
                                localPath = localPath,
                                thumbLocalPath = o.optString("thumbLocalPath", "").ifEmpty { null },
                                needsRedownload = !finishedOffline,
                                failReason = null
                            )
                        )
                    }
                    if (migrated.isNotEmpty()) {
                        dao.upsertAll(migrated)
                    }
                } catch (t: Throwable) {
                    // unreadable legacy list: nothing to migrate
                }
            }
        }
        p.edit().putBoolean("migratedToRoom", true).apply()
    }

    /**
     * Writes an entry both to Room (durable) and straight into the in-memory list (immediately),
     * so queue/capacity decisions right after this call see the change at once instead of waiting
     * for Room's own update notification to come back around.
     */
    @Synchronized
    private fun persist(entry: DownloadEntry) {
        val current = _entries.value
        val idx = current.indexOfFirst { it.messageId == entry.messageId }
        val oldState = current.getOrNull(idx)?.state
        _entries.value = if (idx >= 0) current.toMutableList().also { it[idx] = entry } else current + entry
        // Only a new state can start or stop the service. It watches the progress by itself.
        if (oldState != entry.state) syncForegroundService()
        writes.trySend { dao.upsert(entry.toEntity()) }
    }

    private fun activeCount(): Int = _entries.value.count { it.state == DownloadState.Running }

    /** A number for each group: the group that was queued first is finished first. */
    private fun groupKey(e: DownloadEntry) = "seq_" + (e.groupId ?: ("m" + e.messageId))

    private fun rememberGroup(e: DownloadEntry) {
        val p = prefs ?: return
        val key = groupKey(e)
        val stillWaiting = _entries.value.any {
            it.messageId != e.messageId && groupKey(it) == key && it.state != DownloadState.Done
        }
        if (stillWaiting && p.contains(key)) return
        val next = p.getLong("seq_last", 0L) + 1
        p.edit().putLong("seq_last", next).putLong(key, next).apply()
    }

    // Videos added within this time of each other count as one "added together" batch.
    private const val BATCH_GAP_MS = 1_000L
    private var lastAddedMs = 0L

    private fun rememberBatch(messageId: Long) {
        val p = prefs ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        var batch = p.getLong("batch_last", 0L)
        if (lastAddedMs == 0L || now - lastAddedMs > BATCH_GAP_MS) batch++
        lastAddedMs = now
        p.edit().putLong("batch_last", batch).putLong("batch_$messageId", batch).apply()
    }

    /**
     * The order of the line: what was added first is downloaded first. Videos added together go in
     * season and episode order. Entries saved before this rule have no batch number, so they stay
     * ahead of newer ones, in their old group order.
     */
    private fun lineOrder(): Comparator<DownloadEntry> = compareBy(
        { prefs?.getLong("batch_" + it.messageId, 0L) ?: 0L },
        { prefs?.getLong(groupKey(it), 0L) ?: 0L },
        { numberFromTitle(it.title)?.first ?: 0 },
        { numberFromTitle(it.title)?.second ?: (it.episodeOrder + 1) },
        { it.messageId }
    )

    /** For the Downloads screen: running on top, then the line, then paused and failed. */
    fun sortedForDisplay(list: List<DownloadEntry>): List<DownloadEntry> {
        val line = lineOrder()
        return list.sortedWith(
            compareBy<DownloadEntry> {
                when (it.state) {
                    DownloadState.Running -> 0
                    DownloadState.Queued -> 1
                    else -> 2
                }
            }.then(line)
        )
    }

    /** Waits a moment, so a whole batch is in the line before the first one is picked. */
    private fun promoteSoon() {
        scope.launch {
            delay(300)
            promoteQueued()
        }
    }

    /**
     * Starts the next Queued entries, in line order, until MAX_ACTIVE slots are full. Does nothing
     * without the allowed network or before Telegram is logged in.
     */
    @Synchronized
    private fun promoteQueued() {
        if (!networkAllowed()) return
        if (TelegramAuth.state.value !is AuthState.Ready) return
        val free = MAX_ACTIVE - activeCount()
        if (free <= 0) return
        val next = _entries.value.filter { it.state == DownloadState.Queued }
            .sortedWith(lineOrder())
            .take(free)
        for (e in next) {
            // The slot is taken at once, so the order does not depend on which answer comes first.
            val running = e.copy(state = DownloadState.Running)
            persist(running)
            resolveAndStart(running)
        }
    }

    /** Downloads that were running when the app closed go back into the line. */
    private fun autoResumeOnStartup(list: List<DownloadEntry>) {
        for (entry in list) {
            if (entry.state == DownloadState.Running) persist(entry.copy(state = DownloadState.Queued))
        }
        promoteSoon()
    }

    /**
     * Phase 2: re-asks TDLib for this entry's message (local database first, so it can work with no
     * network, then the server) and turns it back into fresh file ids. Returns null if the message
     * can no longer be resolved, or if it resolves to a different real file (a uniqueId mismatch).
     */
    private fun resolveFresh(entry: DownloadEntry, onResult: (MediaItem?) -> Unit) {
        if (entry.chatId == 0L || entry.messageId == 0L) {
            onResult(null)
            return
        }
        TelegramAuth.request(TdApi.GetMessageLocally(entry.chatId, entry.messageId)) { r ->
            val fromLocal = (r as? TdApi.Message)?.let { ChannelRepository.itemFromMessage(it) }
            if (fromLocal != null) {
                onResult(verifyUniqueId(entry, fromLocal))
            } else {
                TelegramAuth.request(TdApi.GetMessage(entry.chatId, entry.messageId)) { r2 ->
                    val fromServer = (r2 as? TdApi.Message)?.let { ChannelRepository.itemFromMessage(it) }
                    onResult(verifyUniqueId(entry, fromServer))
                }
            }
        }
    }

    private fun verifyUniqueId(entry: DownloadEntry, resolved: MediaItem?): MediaItem? {
        if (resolved == null || resolved.videoFileId == 0) return null
        if (entry.uniqueId.isNotEmpty() && resolved.uniqueId.isNotEmpty() && entry.uniqueId != resolved.uniqueId) {
            // Phase 2: never reuse or overwrite this entry with a different real file
            return null
        }
        return resolved
    }

    /**
     * Phase 3: resolves fresh ids for [entry] and, once resolved, either starts it (if a slot is
     * free and [forceQueued] is not set) or leaves it Queued. Shared by the Start button, the
     * startup auto-resume and the queue's own promotion.
     */
    private fun resolveAndStart(entry: DownloadEntry) {
        resolveFresh(entry) { resolved ->
          synchronized(this) {
            // It may have been removed or finished while Telegram was answering.
            val latest = _entries.value.firstOrNull { it.messageId == entry.messageId }
            if (latest == null || latest.state == DownloadState.Paused && entry.state == DownloadState.Running ||
                latest.state == DownloadState.Done && latest.localPath != null) {
                return@synchronized
            }
            if (resolved != null) {
                val others = _entries.value.count {
                    it.state == DownloadState.Running && it.messageId != entry.messageId
                }
                val nextState = if (others < MAX_ACTIVE && networkAllowed()) {
                    DownloadState.Running
                } else {
                    DownloadState.Queued
                }
                val refreshed = entry.copy(
                    fileId = resolved.videoFileId,
                    thumbFileId = if (resolved.thumbnailFileId != 0) resolved.thumbnailFileId else entry.thumbFileId,
                    uniqueId = resolved.uniqueId.ifEmpty { entry.uniqueId },
                    state = nextState,
                    needsRedownload = false,
                    failReason = null
                )
                persist(refreshed)
                if (nextState == DownloadState.Running) {
                    requestDownload(refreshed)
                }
            } else {
                persist(entry.copy(state = DownloadState.Paused, needsRedownload = true))
            }
          }
        }
    }

    @Synchronized
    private fun onFileUpdate(file: TdApi.File) {
        // An old entry may still hold this file number from before a restart, so check that it is
        // the same real file, and prefer the one that is downloading now.
        val matches = _entries.value.filter { it.fileId == file.id && sameFile(it, file) }
        val entry = matches.firstOrNull { it.state == DownloadState.Running }
            ?: matches.firstOrNull { it.state != DownloadState.Done }
            ?: matches.firstOrNull()
            ?: return
        val local = file.local
        val done = local != null && local.isDownloadingCompleted
        // A late progress message must not undo a finished download.
        if (!done && entry.state == DownloadState.Done) return
        if (!done) {
            // fix1: throttle progress writes to at most one every 700ms per file
            val now = System.currentTimeMillis()
            val last = lastProgressMs[file.id] ?: 0L
            if (now - last < 700L) return
            lastProgressMs[file.id] = now
        } else {
            lastProgressMs.remove(file.id)
        }
        val total = maxOf(file.size.toLong(), file.expectedSize.toLong(), entry.sizeBytes)
        val bytes = if (done) total else (local?.downloadedSize?.toLong() ?: entry.downloadedBytes)
        val newState = if (done) DownloadState.Done else entry.state
        // fix2: remember the on-disk path once the video is fully downloaded
        val newLocalPath = if (done) (local?.path?.takeIf { it.isNotEmpty() } ?: entry.localPath) else entry.localPath
        if (newState != entry.state || bytes != entry.downloadedBytes || total != entry.sizeBytes || newLocalPath != entry.localPath) {
            persist(entry.copy(sizeBytes = total, downloadedBytes = bytes, state = newState, localPath = newLocalPath))
        }
        if (done) {
            // Phase 3: this slot is now free, so let the next queued episode start.
            promoteQueued()
        }
    }

    private fun sameFile(entry: DownloadEntry, file: TdApi.File): Boolean {
        val id = file.remote?.uniqueId ?: ""
        return entry.uniqueId.isEmpty() || id.isEmpty() || id == entry.uniqueId
    }

    /**
     * Safety net: asks Telegram about every running download. A finished one is marked Done, one
     * that stopped by itself is started again, and waiting ones are moved up.
     */
    private fun checkRunning() {
        for (e in _entries.value) {
            if (e.state != DownloadState.Running) continue
            TelegramAuth.request(TdApi.GetFile(e.fileId)) { r ->
                if (r !is TdApi.File || !sameFile(e, r)) return@request
                TdFileStateRegistry.update(r)
                onFileUpdate(r)
                val local = r.local ?: return@request
                val stillRunning = _entries.value.any {
                    it.messageId == e.messageId && it.state == DownloadState.Running
                }
                if (stillRunning && !local.isDownloadingCompleted && !local.isDownloadingActive && networkAllowed()) {
                    requestDownload(e)
                }
            }
        }
        promoteQueued()
        repairThumbs()
    }

    private val thumbLock = Mutex()
    private val thumbTried = HashSet<String>()
    private var overridesAsked = false

    /** Gives every saved episode its own picture, also repairing ones saved before. */
    private fun repairThumbs() {
        val context = appContext ?: return
        if (TelegramAuth.state.value !is AuthState.Ready) return
        if (!overridesAsked) {
            overridesAsked = true
            ConfigRepository.refresh()
            return
        }
        scope.launch {
            if (!thumbLock.tryLock()) return@launch
            try {
                for (e in _entries.value) {
                    if (DownloadThumbs.ownPath(e) != null) continue
                    // One try while downloading and one more when finished.
                    if (!thumbTried.add("" + e.messageId + (e.state == DownloadState.Done))) continue
                    val path = DownloadThumbs.create(context, e) ?: continue
                    synchronized(this@DownloadManager) {
                        val latest = _entries.value.firstOrNull { it.messageId == e.messageId }
                        if (latest != null) {
                            persist(latest.copy(thumbLocalPath = path))
                        } else {
                            DownloadThumbs.delete(context, e.messageId)
                        }
                    }
                }
            } finally {
                thumbLock.unlock()
            }
        }
    }

    private fun requestDownload(entry: DownloadEntry) {
        TelegramAuth.request(TdApi.DownloadFile(entry.fileId, 30, 0, 0, false)) { r ->
            if (r is TdApi.File) {
                TdFileStateRegistry.update(r)
                onFileUpdate(r)
            } else if (r is TdApi.Error) {
                // Phase 3: TDLib rejected the request outright (for example, the file is no longer
                // downloadable) - show why instead of leaving the progress bar frozen.
                onDownloadFailed(entry.messageId, r.message)
            }
        }
    }

    @Synchronized
    private fun onDownloadFailed(messageId: Long, reason: String?) {
        val entry = _entries.value.firstOrNull {
            it.messageId == messageId && it.state == DownloadState.Running
        } ?: return
        persist(entry.copy(state = DownloadState.Failed, failReason = reason?.ifBlank { null } ?: "Download failed"))
        promoteQueued()
    }

    /** Adds a video to the downloads and starts (or queues) its download. */
    fun enqueue(fileId: Int, sizeBytes: Long, title: String): EnqueueResult {
        if (fileId == 0) return EnqueueResult.Unavailable
        val known = ChannelRepository.knownItem(fileId) ?: return EnqueueResult.Unavailable
        if (!known.canBeSaved) return EnqueueResult.Unavailable
        val messageId = known.messageId
        if (messageId == 0L) return EnqueueResult.Unavailable
        val mainId = QualityStore.mainOf(messageId)
        // The same post first, so an unlinked copy never overwrites its own saved row.
        var existing = _entries.value.firstOrNull { it.messageId == messageId }
            ?: _entries.value.firstOrNull { it.videoId == mainId }
        // An unfinished download in another quality gives way to the one picked now.
        var replaced: DownloadEntry? = null
        if (existing != null && existing.messageId != messageId && existing.state != DownloadState.Done &&
            existing.state != DownloadState.Running && existing.state != DownloadState.Queued
        ) {
            replaced = existing
            existing = null
        }
        if (existing != null) {
            return when (existing.state) {
                DownloadState.Done -> EnqueueResult.AlreadyDownloaded
                DownloadState.Running, DownloadState.Queued -> EnqueueResult.AlreadyQueued
                else -> {
                    start(existing.messageId)
                    EnqueueResult.Added
                }
            }
        }
        val neededBytes = maxOf(sizeBytes, known.sizeBytes)
        // Room that the running and waiting downloads will still take is not free for this one.
        val reserved = _entries.value.filter { it.isActive() }
            .sumOf { (it.sizeBytes - it.downloadedBytes).coerceAtLeast(0L) }
        if (neededBytes > 0L &&
            freeBytes() + (replaced?.downloadedBytes ?: 0L) - reserved < neededBytes + SPACE_MARGIN_BYTES
        ) {
            return EnqueueResult.NotEnoughSpace
        }
        // Removed only now that the new download is sure to be added.
        replaced?.let { old -> removeWhere { it.messageId == old.messageId } }
        val group = SeriesRepository.series.value.firstOrNull { it.episodeIds.contains(mainId) }
        val nextState = DownloadState.Queued
        val entry = DownloadEntry(
            messageId = messageId,
            chatId = ChannelRepository.currentChatId(),
            fileId = fileId,
            uniqueId = known.uniqueId,
            title = title.ifBlank { "Video" },
            groupId = group?.id,
            groupTitle = group?.title,
            episodeOrder = group?.episodeIds?.indexOf(mainId) ?: -1,
            sizeBytes = neededBytes,
            durationSec = known.durationSec,
            thumbFileId = known.thumbnailFileId,
            state = nextState,
            downloadedBytes = 0L,
            needsRedownload = false,
            mainId = mainId,
            quality = QualityStore.labelOf(messageId)
        )
        rememberGroup(entry)
        rememberBatch(entry.messageId)
        persist(entry)
        promoteSoon()
        return EnqueueResult.Added
    }

    fun start(messageId: Long) {
        val entry = _entries.value.firstOrNull { it.messageId == messageId } ?: return
        if (entry.state == DownloadState.Running || entry.needsRedownload && entry.chatId == 0L) return
        persist(entry.copy(state = DownloadState.Queued, needsRedownload = false, failReason = null))
        promoteSoon()
    }

    @Synchronized
    fun pause(messageId: Long) {
        val entry = _entries.value.firstOrNull { it.messageId == messageId } ?: return
        // A waiting entry has nothing to stop, and its old file number may belong to another video.
        if (entry.state == DownloadState.Running) {
            TelegramAuth.request(TdApi.CancelDownloadFile(entry.fileId, false)) { }
        }
        persist(entry.copy(state = DownloadState.Paused))
        // Phase 3: pausing a running download frees a slot for a queued one.
        promoteQueued()
    }

    /**
     * Phase 3: stops the download, deletes any partial file, and removes the item from the list
     * entirely (the user now confirms this in the UI before it is called).
     */
    fun cancel(messageId: Long) = remove(messageId)

    /** Removes a video from the downloads and deletes its file (the UI confirms this first). */
    @Synchronized
    fun remove(messageId: Long) {
        val entry = _entries.value.firstOrNull { it.messageId == messageId } ?: return
        discard(entry)
        _entries.value = _entries.value.filter { it.messageId != entry.messageId }
        syncForegroundService()
        writes.trySend { dao.deleteByMessageId(entry.messageId) }
        promoteQueued()
    }

    /**
     * Deletes an entry's files. The file number is asked for again first, because an old one may
     * belong to another video after a restart. The saved path is deleted directly as well.
     */
    private fun discard(entry: DownloadEntry) {
        appContext?.let { DownloadThumbs.delete(it, entry.messageId) }
        resolveFresh(entry) { resolved ->
            val deletePath = { entry.localPath?.let { File(it).delete() } }
            if (resolved != null) {
                TelegramAuth.request(TdApi.CancelDownloadFile(resolved.videoFileId, false)) {
                    TelegramAuth.request(TdApi.DeleteFile(resolved.videoFileId)) { deletePath() }
                }
            } else {
                deletePath()
            }
        }
    }

    /** Removes many entries in one step, so no waiting one starts in the middle. */
    @Synchronized
    private fun removeWhere(match: (DownloadEntry) -> Boolean) {
        val gone = _entries.value.filter(match)
        if (gone.isEmpty()) return
        val ids = gone.map { it.messageId }.toSet()
        _entries.value = _entries.value.filter { it.messageId !in ids }
        syncForegroundService()
        for (e in gone) {
            discard(e)
            writes.trySend { dao.deleteByMessageId(e.messageId) }
        }
        promoteQueued()
    }

    /** Stops and deletes everything that is not finished: running, waiting, paused and failed. */
    fun cancelAll() = removeWhere { it.state != DownloadState.Done }

    /** Deletes the finished videos only. */
    fun removeDownloaded() = removeWhere { it.state == DownloadState.Done }

    fun removeAll() = removeWhere { true }

    /** Deletes the chosen saved videos, found by their message ids. */
    fun removeMessages(ids: Set<Long>) = removeWhere { it.messageId in ids }

    /** Phase 3: wipes every saved download (TDLib files and the Room list) on logout. */
    fun clearForLogout() {
        removeAll()
        lastProgressMs.clear()
    }

    /** Stops everything at once: the running ones and the ones waiting in line. */
    @Synchronized
    fun pauseAll() {
        for (e in _entries.value) {
            if (e.state != DownloadState.Running && e.state != DownloadState.Queued) continue
            if (e.state == DownloadState.Running) {
                TelegramAuth.request(TdApi.CancelDownloadFile(e.fileId, false)) { }
            }
            persist(e.copy(state = DownloadState.Paused))
        }
    }

    /**
     * Resumes every paused download. Entries marked [DownloadEntry.needsRedownload] are skipped -
     * they could not be safely matched back to a real file, so they need the user to save that
     * episode again rather than a plain resume.
     */
    fun resumeAll() {
        for (e in _entries.value) {
            if ((e.state == DownloadState.Paused || e.state == DownloadState.Failed) && !e.needsRedownload) {
                start(e.messageId)
            }
        }
    }

    /** Checks every saved file against what is really on the phone. */
    fun refreshAll() {
        for (entry in _entries.value) {
            if (entry.state == DownloadState.Done && entry.localPath != null) {
                // fix2/Phase 2: a finished download whose file is on disk needs no TDLib lookup at all
                continue
            }
            val cid = if (entry.chatId != 0L) entry.chatId else ChannelRepository.currentChatId()
            if (cid == 0L || entry.messageId == 0L) {
                if (!entry.needsRedownload) persist(entry.copy(needsRedownload = true))
                continue
            }
            val withChat = if (entry.chatId == cid) entry else entry.copy(chatId = cid)
            resolveFresh(withChat) { resolved ->
                if (resolved != null) {
                    TelegramAuth.request(TdApi.GetFile(resolved.videoFileId)) { r ->
                        if (r is TdApi.File) {
                            val local = r.local
                            val done = local != null && local.isDownloadingCompleted
                            val newState = when {
                                done -> DownloadState.Done
                                withChat.state == DownloadState.Done -> DownloadState.Paused
                                else -> withChat.state
                            }
                            val total = maxOf(r.size.toLong(), r.expectedSize.toLong(), withChat.sizeBytes)
                            val bytes = if (done) total else (local?.downloadedSize?.toLong() ?: withChat.downloadedBytes)
                            val newLocalPath = if (done) (local?.path?.takeIf { it.isNotEmpty() } ?: withChat.localPath) else withChat.localPath
                            synchronized(this@DownloadManager) {
                                // Build on the newest entry: it may have moved in the line meanwhile.
                                val latest = _entries.value.firstOrNull { it.messageId == withChat.messageId }
                                if (latest != null) {
                                    persist(
                                        latest.copy(
                                            fileId = resolved.videoFileId,
                                            uniqueId = resolved.uniqueId.ifEmpty { latest.uniqueId },
                                            sizeBytes = total,
                                            downloadedBytes = bytes,
                                            state = if (done) DownloadState.Done
                                                else if (latest.state == DownloadState.Done) DownloadState.Paused
                                                else latest.state,
                                            localPath = newLocalPath,
                                            needsRedownload = false
                                        )
                                    )
                                }
                            }
                        }
                    }
                } else {
                    synchronized(this@DownloadManager) {
                        // It may have been removed while Telegram was answering: do not bring it back.
                        val latest = _entries.value.firstOrNull { it.messageId == withChat.messageId }
                        if (latest != null && latest.state != DownloadState.Done) {
                            persist(latest.copy(needsRedownload = true))
                        }
                    }
                }
            }
        }
    }

    fun freeBytes(): Long {
        val ctx = appContext ?: return 0L
        return runCatching { StatFs(ctx.filesDir.absolutePath).availableBytes }.getOrDefault(0L)
    }
}
