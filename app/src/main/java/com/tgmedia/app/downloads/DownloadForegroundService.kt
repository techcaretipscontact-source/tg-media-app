package com.tgmedia.app.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.tgmedia.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Phase 4: a foreground service whose only job is to keep Android from freezing or killing
 * active TDLib downloads once the app is backgrounded, and to show a status-bar notification
 * with their progress while that is happening.
 *
 * The service does not run any download logic itself - [DownloadManager] already does that
 * (TDLib keeps working as long as the process is alive). [sync] is the only entry point the
 * rest of the app needs to call: it starts this service the moment any entry is Running and
 * stops it the moment none are, so its lifetime always matches whether there is real work to
 * protect. While running, it reads [DownloadManager.entries] directly to build the notification.
 */
class DownloadForegroundService : Service() {

    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Default + job)
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        createChannel()
        // A foreground service must call startForeground within moments of being started - this
        // puts a notification up immediately with whatever is already known, then the collector
        // below keeps it current as progress comes in.
        // Android 15+ can refuse this once the daily background time is used up. Pause instead of
        // crashing; the time starts again when the person opens the app.
        val started = runCatching { startForegroundCompat(buildNotification(DownloadManager.entries.value)) }
        if (started.isFailure) {
            DownloadManager.pauseAll()
            stopSelf()
            return
        }
        scope.launch {
            DownloadManager.entries
                .map { list -> list.filter { it.state == DownloadState.Running || it.state == DownloadState.Queued } }
                .distinctUntilChanged()
                .collect { relevant ->
                    if (relevant.isEmpty()) {
                        // Nothing left to protect. DownloadManager.sync() also sends stopService
                        // for this case, but checking here too covers the in-between frame where
                        // the last Running entry finished or was paused right as this collects.
                        stopSelf()
                    } else {
                        notificationManager.notify(NOTIF_ID, buildNotification(relevant))
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    /**
     * Android 15+: a dataSync service gets about 6 hours a day in the background. When that runs
     * out the service must stop within seconds, or the system crashes the app.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        DownloadManager.pauseAll()
        stopSelf()
    }

    override fun onDestroy() {
        job.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun buildNotification(entries: List<DownloadEntry>): Notification {
        val running = entries.filter { it.state == DownloadState.Running }
        val queued = entries.count { it.state == DownloadState.Queued }
        val queuedSuffix = if (queued > 0) " \u2022 $queued queued" else ""

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        when {
            running.isEmpty() -> builder
                .setContentTitle(if (queued > 0) "Waiting to download" else "Downloads paused")
                .setContentText(if (queued > 0) "$queued video" + (if (queued == 1) "" else "s") + " queued" else null)

            running.size == 1 -> {
                val e = running[0]
                val pct = (e.progress * 100).toInt()
                builder.setContentTitle(e.title)
                    .setContentText(formatBytes(e.downloadedBytes) + " of " + formatBytes(e.sizeBytes) + queuedSuffix)
                    .setProgress(100, pct, e.sizeBytes <= 0L)
            }

            else -> {
                val totalBytes = running.sumOf { it.sizeBytes }
                val doneBytes = running.sumOf { it.downloadedBytes }
                val pct = if (totalBytes > 0L) ((doneBytes.toDouble() / totalBytes.toDouble()) * 100).toInt() else 0
                builder.setContentTitle("Downloading " + running.size + " videos")
                    .setContentText(formatBytes(doneBytes) + " of " + formatBytes(totalBytes) + queuedSuffix)
                    .setProgress(100, pct, totalBytes <= 0L)
            }
        }

        return builder.build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows progress while videos are being saved offline"
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "downloads"
        private const val NOTIF_ID = 4201

        /**
         * Starts or stops the service to match [entries]. Safe to call on every change to the
         * download list - starting an already-running service, or stopping an already-stopped
         * one, is a harmless no-op.
         */
        fun sync(context: Context, entries: List<DownloadEntry>) {
            // Stays on while something waits in line too: Android may refuse to start it again
            // from the background between two episodes.
            val hasRunning = entries.any { it.state == DownloadState.Running }
            val hasQueued = entries.any { it.state == DownloadState.Queued }
            val intent = Intent(context, DownloadForegroundService::class.java)
            if (hasRunning) {
                runCatching { ContextCompat.startForegroundService(context, intent) }
            } else if (!hasQueued) {
                context.stopService(intent)
            }
        }
    }
}
