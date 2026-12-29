package com.taptech.mediasaver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class DownloadProgressState(
    val isDownloading: Boolean = false,
    val progress: Float = 0f,
    val statusText: String = "",
    val activeTitle: String = "",
    val errorSummary: String? = null,
    val errorRaw: String? = null,
    val successMessage: String? = null
)

class DownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var notificationManager: NotificationManager

    @Volatile
    private var activeProcessId: String? = null

    override fun onCreate() {
        super.onCreate()
        AppPrefs.init(this)
        HistoryStore.init(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val s = stringsFor(AppPrefs.language.value)
        when (intent?.action) {
            ACTION_CANCEL -> {
                activeProcessId?.let { pid ->
                    serviceScope.launch {
                        try {
                            YoutubeDL.getInstance().destroyProcessById(pid)
                        } catch (_: Exception) {
                        }
                    }
                }
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Media" }
                val isAudio = intent.getBooleanExtra(EXTRA_IS_AUDIO, false)
                val qualityHeight = intent.getIntExtra(EXTRA_HEIGHT, -1).takeIf { it > 0 }
                val audioFormat = intent.getStringExtra(EXTRA_AUDIO_FORMAT).orEmpty().ifBlank { "mp3" }
                val modeLabel = intent.getStringExtra(EXTRA_MODE_LABEL).orEmpty()

                if (url.isBlank() || _state.value.isDownloading) {
                    return START_NOT_STICKY
                }

                startForegroundSafely(buildProgressNotification(title, 0, s.notifStarting, s.cancelBtn))
                launchDownload(url, title, isAudio, qualityHeight, audioFormat, modeLabel)
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundSafely(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID_PROGRESS, notification)
        }
    }

    private fun launchDownload(
        url: String,
        title: String,
        isAudio: Boolean,
        height: Int?,
        audioFormat: String,
        modeLabel: String
    ) {
        val s = stringsFor(AppPrefs.language.value)
        val processId = UUID.randomUUID().toString()
        activeProcessId = processId

        _state.value = DownloadProgressState(
            isDownloading = true,
            progress = 0f,
            statusText = s.notifStarting,
            activeTitle = title
        )

        serviceScope.launch {
            try {
                val outputDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "MediaSaver"
                ).apply { if (!exists()) mkdirs() }

                val beforeFiles = outputDir.listFiles()?.map { it.absolutePath }?.toSet().orEmpty()

                val request = YoutubeDLRequest(url).apply {
                    addOption("--no-playlist")
                    addOption("--no-mtime")
                    addOption("-o", File(outputDir, "%(title).80B.%(ext)s").absolutePath)

                    if (isAudio) {
                        addOption("-x")
                        addOption("--audio-format", audioFormat)
                        addOption("--audio-quality", "0")
                    } else {
                        if (height != null) {
                            addOption(
                                "-f",
                                "bestvideo[height<=${height}]+bestaudio/best[height<=${height}]/best"
                            )
                        } else {
                            addOption("-f", "bestvideo+bestaudio/best")
                        }
                        addOption("--merge-output-format", "mp4")
                    }
                }

                var lastNotifTime = 0L
                YoutubeDL.getInstance().execute(request, processId) { progress, _, line ->
                    val clamped = progress.coerceIn(0f, 100f)
                    val cleanLine = if (line.isNotBlank()) line.take(90) else s.notifDownloading
                    _state.update {
                        it.copy(progress = clamped, statusText = cleanLine)
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastNotifTime > 700L || clamped >= 100f) {
                        lastNotifTime = now
                        notificationManager.notify(
                            NOTIF_ID_PROGRESS,
                            buildProgressNotification(title, clamped.toInt(), cleanLine, s.cancelBtn)
                        )
                    }
                }

                val newFile = outputDir.listFiles()
                    ?.filter { it.isFile && it.absolutePath !in beforeFiles }
                    ?.maxByOrNull { it.lastModified() }
                    ?: outputDir.listFiles()?.filter { it.isFile }?.maxByOrNull { it.lastModified() }

                val savedPath = newFile?.absolutePath ?: outputDir.absolutePath
                val displayTitle = if (title != "Media") title else (newFile?.nameWithoutExtension ?: title)

                MediaScannerConnection.scanFile(
                    applicationContext,
                    arrayOf(savedPath),
                    null,
                    null
                )

                HistoryStore.addRecord(
                    DownloadRecord(
                        title = displayTitle,
                        url = url,
                        modeLabel = modeLabel,
                        isAudio = isAudio,
                        filePath = savedPath
                    )
                )

                _state.value = DownloadProgressState(
                    isDownloading = false,
                    progress = 100f,
                    statusText = s.notifCompleted,
                    activeTitle = displayTitle,
                    successMessage = s.savedMsg
                )
                notifyCompleted(displayTitle, s.notifCompleted)
            } catch (e: Exception) {
                val raw = e.localizedMessage ?: "Download failed"
                val isCancelled = raw.contains("cancel", ignoreCase = true) ||
                    raw.contains("destroyed", ignoreCase = true)
                val summary = when {
                    isCancelled -> s.errCancelled
                    raw.contains("login required", true) || raw.contains("rate-limit", true) -> s.errLoginRequired
                    raw.contains("older than 90 days", true) -> s.errOutdatedEngine
                    else -> s.errDownloadFailed
                }
                _state.value = DownloadProgressState(
                    isDownloading = false,
                    progress = 0f,
                    statusText = summary,
                    activeTitle = title,
                    errorSummary = summary,
                    errorRaw = if (isCancelled) null else raw
                )
                if (!isCancelled) {
                    notifyError(title, summary, s.notifFailed)
                }
            } finally {
                activeProcessId = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val s = stringsFor(AppPrefs.language.value)
            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS,
                s.notifProgressChannel,
                NotificationManager.IMPORTANCE_LOW
            )
            val doneChannel = NotificationChannel(
                CHANNEL_DONE,
                s.notifDoneChannel,
                NotificationManager.IMPORTANCE_DEFAULT
            )
            notificationManager.createNotificationChannel(progressChannel)
            notificationManager.createNotificationChannel(doneChannel)
        }
    }

    private fun buildProgressNotification(
        title: String,
        progress: Int,
        status: String,
        cancelLabel: String
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DownloadService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText("$progress% • $status")
            .setProgress(100, progress, progress == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, cancelLabel, cancelIntent)
            .build()
    }

    private fun notifyCompleted(title: String, header: String) {
        val openIntent = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(header)
            .setContentText(title)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        notificationManager.notify(NOTIF_ID_RESULT + (System.currentTimeMillis() % 1000).toInt(), notif)
    }

    private fun notifyError(title: String, summary: String, header: String) {
        val notif = NotificationCompat.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("$header: $title")
            .setContentText(summary)
            .setAutoCancel(true)
            .build()
        notificationManager.notify(NOTIF_ID_RESULT + (System.currentTimeMillis() % 1000).toInt(), notif)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.taptech.mediasaver.START_DOWNLOAD"
        const val ACTION_CANCEL = "com.taptech.mediasaver.CANCEL_DOWNLOAD"
        const val EXTRA_URL = "extra_url"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_IS_AUDIO = "extra_is_audio"
        const val EXTRA_HEIGHT = "extra_height"
        const val EXTRA_AUDIO_FORMAT = "extra_audio_format"
        const val EXTRA_MODE_LABEL = "extra_mode_label"

        private const val CHANNEL_PROGRESS = "mediasaver_progress"
        private const val CHANNEL_DONE = "mediasaver_done"
        private const val NOTIF_ID_PROGRESS = 1001
        private const val NOTIF_ID_RESULT = 2000

        private val _state = MutableStateFlow(DownloadProgressState())
        val state: StateFlow<DownloadProgressState> = _state.asStateFlow()

        fun clearMessages() {
            _state.update { it.copy(errorSummary = null, errorRaw = null, successMessage = null) }
        }
    }
}
