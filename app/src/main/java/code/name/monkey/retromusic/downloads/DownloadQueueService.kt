/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.activities.DownloadQueueActivity
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadQueueService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var worker: Job? = null
    private var activeId: String? = null

    override fun onCreate() {
        super.onCreate()
        DownloadQueueStore.initialize(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startForegroundCompat()
        when (intent?.action) {
            ACTION_ENQUEUE -> {
                val url = intent.getStringExtra(EXTRA_URL)
                if (!url.isNullOrBlank()) {
                    DownloadQueueStore.enqueue(
                        url,
                        intent.getBooleanExtra(EXTRA_AUDIO, false),
                        intent.getIntExtra(EXTRA_QUALITY, 0)
                    )
                }
                processQueue()
            }
            ACTION_PAUSE -> {
                pause(intent.getStringExtra(EXTRA_ID))
                processQueue()
            }
            ACTION_RESUME, ACTION_RETRY -> {
                intent.getStringExtra(EXTRA_ID)?.let { id ->
                    DownloadQueueStore.update(id) {
                        it.copy(status = DownloadStatus.QUEUED, statusText = "")
                    }
                }
                processQueue()
            }
            ACTION_CANCEL -> {
                cancelDownload(intent.getStringExtra(EXTRA_ID))
                processQueue()
            }
            ACTION_PROCESS -> processQueue()
            else -> processQueue()
        }
        return START_NOT_STICKY
    }

    private fun processQueue() {
        if (worker?.isActive == true) return
        worker = serviceScope.launch {
            while (true) {
                val item = DownloadQueueStore.nextQueued() ?: break
                val wifiOnly = getSharedPreferences("retro_plus_download_options", MODE_PRIVATE)
                    .getBoolean("wifi_only", false)
                if (wifiOnly && getSystemService(android.net.ConnectivityManager::class.java)
                        .isActiveNetworkMetered
                ) {
                    DownloadQueueStore.update(item.id) {
                        it.copy(
                            status = DownloadStatus.PAUSED,
                            statusText = getString(R.string.download_wifi_waiting)
                        )
                    }
                    continue
                }
                activeId = item.id
                DownloadQueueStore.update(item.id) {
                    it.copy(status = DownloadStatus.DOWNLOADING, statusText = "")
                }
                try {
                    val publishedCount = withContext(Dispatchers.IO) { executeDownload(item) }
                    val completionStatus = if (publishedCount > 0) {
                        getString(R.string.download_files_published, publishedCount)
                    } else {
                        getString(R.string.download_command_completed)
                    }
                    // Keep a pause or cancel that arrived while the download was finishing
                    DownloadQueueStore.update(item.id) {
                        if (it.status != DownloadStatus.DOWNLOADING) it else it.copy(
                            status = DownloadStatus.COMPLETED,
                            progress = 100,
                            statusText = completionStatus
                        )
                    }
                    notifyCompleted(item.id)
                } catch (error: Exception) {
                    val current = DownloadQueueStore.get(item.id)
                    if (current?.status == DownloadStatus.DOWNLOADING) {
                        DownloadQueueStore.update(item.id) {
                            it.copy(
                                status = DownloadStatus.FAILED,
                                statusText = error.message ?: error.javaClass.simpleName
                            )
                        }
                    }
                } finally {
                    activeId = null
                    updateNotification()
                }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun executeDownload(item: DownloadItem): Int {
        val outputDirectory = DownloadOutputPublisher.workingDirectory(this, item.id)
        YoutubeDL.getInstance().init(applicationContext)
        
         FFmpeg.getInstance().init(applicationContext)
         val request = createRequest(item, outputDirectory)
        // Paused or cancelled while the tools were starting
        if (DownloadQueueStore.get(item.id)?.status != DownloadStatus.DOWNLOADING) return 0
        YoutubeDL.getInstance().execute(request, PROCESS_PREFIX + item.id) { progress, eta, line ->
            val percent = progress.toInt().coerceIn(0, 100)
            DownloadQueueStore.update(item.id) {
                val name = line.substringAfter("Destination: ", "").substringAfterLast('/')
                    .replace(Regex("\\.f\\d+(?=\\.\\w+$)"), "")
                it.copy(
                    progress = percent,
                    statusText = line.ifBlank { formatEta(eta) },
                    title = name.ifBlank { it.title }
                )
            }
            serviceScope.launch(Dispatchers.Main) { updateNotification() }
        }
        return DownloadOutputPublisher.publish(this, outputDirectory) { uri ->
            DownloadQueueStore.update(item.id) { it.copy(fileUri = uri.toString()) }
        }
    }

    private fun createRequest(item: DownloadItem, outputDirectory: File): YoutubeDLRequest {
        val request = YoutubeDLRequest(item.url)
            .addOption("--no-playlist")
            .addOption("--newline")
            .addOption("--continue")
            .addOption("--retries", "10")
            .addOption("--fragment-retries", "10")
            .addOption("-o", File(outputDirectory, "%(title).180B.%(ext)s").absolutePath)
        if (item.isAudio) {
            request.addOption("-f", "bestaudio/best")
                .addOption("--extract-audio")
                .addOption("--audio-format", "mp3")
                .addOption(
                    "--audio-quality",
                    when (item.quality) {
                        1 -> "5"
                        2 -> "9"
                        else -> "0"
                    }
                )
        } else {
            request.addOption(
                "-f",
                when (item.quality) {
                    1 -> "bestvideo[height<=1080]+bestaudio/best[height<=1080]/best"
                    2 -> "bestvideo[height<=720]+bestaudio/best[height<=720]/best"
                    3 -> "bestvideo[height<=480]+bestaudio/best[height<=480]/best"
                    else -> "bestvideo*+bestaudio/best"
                }
            ).addOption("--merge-output-format", "mp4")
        }
        return request
    }

    private fun pause(id: String?) {
        if (id == null) return
        DownloadQueueStore.update(id) {
            it.copy(status = DownloadStatus.PAUSED, statusText = "")
        }
        if (activeId == id) {
            YoutubeDL.getInstance().destroyProcessById(PROCESS_PREFIX + id)
        }
    }

    private fun cancelDownload(id: String?) {
        if (id == null) return
        DownloadQueueStore.update(id) {
            it.copy(status = DownloadStatus.CANCELLED, statusText = "")
        }
        if (activeId == id) {
            YoutubeDL.getInstance().destroyProcessById(PROCESS_PREFIX + id)
        }
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notifyCompleted(id: String) {
        val item = DownloadQueueStore.get(id) ?: return
        if (item.status != DownloadStatus.COMPLETED) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val openQueue = PendingIntent.getActivity(
            this,
            0,
            Intent(this, DownloadQueueActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(getString(R.string.download_status_completed))
            .setContentText(item.title.ifBlank { item.url })
            .setContentIntent(openQueue)
            .setAutoCancel(true)
        if (item.fileUri.isNotBlank()) {
            val uri = android.net.Uri.parse(item.fileUri)
            if (!(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == "file")) {
                val mime = runCatching { contentResolver.getType(uri) }.getOrNull() ?: "*/*"
                val viewIntent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val openFile = PendingIntent.getActivity(
                    this,
                    id.hashCode(),
                    viewIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(0, getString(R.string.download_open_file), openFile)
            }
        }
        runCatching {
            getSystemService(NotificationManager::class.java).notify(id, COMPLETED_ID, builder.build())
        }
    }

    private fun updateNotification() {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val openQueue = PendingIntent.getActivity(
            this,
            0,
            Intent(this, DownloadQueueActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val current = activeId?.let(DownloadQueueStore::get)
        val activeCount = DownloadQueueStore.all().count {
            it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(getString(R.string.download_notification_title))
            .setContentText(
                current?.let {
                    getString(R.string.download_status_downloading, it.progress)
                } ?: resources.getQuantityString(
                    R.plurals.downloads_in_queue,
                    activeCount,
                    activeCount
                )
            )
            .setContentIntent(openQueue)
            .setOngoing(activeCount > 0)
            .setOnlyAlertOnce(true)
            .setProgress(100, current?.progress ?: 0, current == null)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.download_notification_channel),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    private fun formatEta(seconds: Long): String {
        val safeSeconds = seconds.coerceAtLeast(0)
        return getString(R.string.download_eta, safeSeconds / 60, safeSeconds % 60)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_ENQUEUE = "code.name.monkey.retromusic.downloads.ENQUEUE"
        const val ACTION_PAUSE = "code.name.monkey.retromusic.downloads.PAUSE"
        const val ACTION_RESUME = "code.name.monkey.retromusic.downloads.RESUME"
        const val ACTION_RETRY = "code.name.monkey.retromusic.downloads.RETRY"
        const val ACTION_CANCEL = "code.name.monkey.retromusic.downloads.CANCEL"
        const val ACTION_PROCESS = "code.name.monkey.retromusic.downloads.PROCESS"
        const val EXTRA_URL = "extra_url"
        const val EXTRA_AUDIO = "extra_audio"
        const val EXTRA_QUALITY = "extra_quality"
        const val EXTRA_ID = "extra_download_id"
        private const val PROCESS_PREFIX = "retro-plus-download-"
        private const val CHANNEL_ID = "retro_plus_downloads"
        private const val NOTIFICATION_ID = 8042
        private const val COMPLETED_ID = 8043
    }
}
