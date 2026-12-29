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
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.documentfile.provider.DocumentFile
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class TaskStatus { QUEUED, DOWNLOADING, COMPLETED, FAILED, CANCELLED }

data class DownloadTaskState(
    val id: String,
    val title: String,
    val modeLabel: String,
    val status: TaskStatus = TaskStatus.QUEUED,
    val progress: Float = 0f,
    val speedText: String = "—",
    val sizeText: String = "—",
    val errorSummary: String? = null,
    val errorRaw: String? = null
)

class DownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val concurrencyLimit = Semaphore(MAX_CONCURRENT)
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()
    private val activeConnections = ConcurrentHashMap<String, HttpURLConnection>()
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        AppPrefs.init(this)
        HistoryStore.init(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID)
                if (!taskId.isNullOrBlank()) {
                    cancelledIds.add(taskId)
                    activeConnections.remove(taskId)?.disconnect()
                    serviceScope.launch {
                        try {
                            YoutubeDL.getInstance().destroyProcessById(taskId)
                        } catch (_: Exception) { }
                    }
                    updateTask(taskId) {
                        it.copy(status = TaskStatus.CANCELLED, speedText = "—")
                    }
                    refreshForegroundNotification()
                    stopIfAllIdle()
                }
            }

            ACTION_CLEAR_FINISHED -> {
                _tasks.update { list ->
                    list.filter { it.status == TaskStatus.QUEUED || it.status == TaskStatus.DOWNLOADING }
                }
            }

            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Media" }
                val isDirectFile = intent.getBooleanExtra(EXTRA_IS_DIRECT_FILE, false)
                val isAudio = intent.getBooleanExtra(EXTRA_IS_AUDIO, false)
                val qualityHeight = intent.getIntExtra(EXTRA_HEIGHT, -1).takeIf { it > 0 }
                val audioFormat = intent.getStringExtra(EXTRA_AUDIO_FORMAT).orEmpty().ifBlank { "mp3" }
                val modeLabel = intent.getStringExtra(EXTRA_MODE_LABEL).orEmpty()
                val cachedInfoPath = intent.getStringExtra(EXTRA_INFO_JSON_PATH)

                if (url.isBlank()) return START_NOT_STICKY

                val taskId = UUID.randomUUID().toString()
                val newTask = DownloadTaskState(
                    id = taskId,
                    title = title,
                    modeLabel = modeLabel,
                    status = TaskStatus.QUEUED
                )
                _tasks.update { listOf(newTask) + it.take(19) }

                startForegroundSafely(buildSummaryNotification())

                serviceScope.launch {
                    concurrencyLimit.withPermit {
                        if (cancelledIds.contains(taskId)) {
                            updateTask(taskId) { it.copy(status = TaskStatus.CANCELLED) }
                            return@withPermit
                        }
                        if (isDirectFile) {
                            runDirectFileDownload(taskId, url, title, modeLabel)
                        } else {
                            runMediaDownload(taskId, url, title, isAudio, qualityHeight, audioFormat, modeLabel, cachedInfoPath)
                        }
                    }
                    refreshForegroundNotification()
                    stopIfAllIdle()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun updateTask(taskId: String, transform: (DownloadTaskState) -> DownloadTaskState) {
        _tasks.update { list ->
            list.map { if (it.id == taskId) transform(it) else it }
        }
    }

    private fun stopIfAllIdle() {
        val hasActive = _tasks.value.any {
            it.status == TaskStatus.QUEUED || it.status == TaskStatus.DOWNLOADING
        }
        if (!hasActive) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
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

    private fun refreshForegroundNotification() {
        val active = _tasks.value.filter { it.status == TaskStatus.QUEUED || it.status == TaskStatus.DOWNLOADING }
        if (active.isNotEmpty()) {
            notificationManager.notify(NOTIF_ID_PROGRESS, buildSummaryNotification())
        }
    }

    private fun buildSummaryNotification(): Notification {
        val s = stringsFor(AppPrefs.language.value)
        val active = _tasks.value.filter { it.status == TaskStatus.DOWNLOADING }
        val queued = _tasks.value.count { it.status == TaskStatus.QUEUED }
        val avgProgress = if (active.isNotEmpty()) active.map { it.progress }.average().toInt() else 0

        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (active.size == 1) {
            active.first().title
        } else {
            "${active.size + queued} • ${s.notifDownloading}"
        }
        val text = if (active.size == 1) {
            val t = active.first()
            "$avgProgress% • ${t.speedText} • ${t.sizeText}"
        } else {
            "$avgProgress% (${active.size} active, $queued queued)"
        }

        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(100, avgProgress, active.isEmpty() || avgProgress == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun moveToCustomFolderIfNeeded(localFile: File): String {
        val customUriStr = AppPrefs.customTreeUri.value ?: return localFile.absolutePath
        return try {
            val treeUri = Uri.parse(customUriStr)
            val rootDoc = DocumentFile.fromTreeUri(applicationContext, treeUri) ?: return localFile.absolutePath
            val ext = localFile.extension.lowercase(Locale.ROOT)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            val created = rootDoc.createFile(mime, localFile.name) ?: return localFile.absolutePath
            contentResolver.openOutputStream(created.uri)?.use { out ->
                localFile.inputStream().use { input -> input.copyTo(out) }
            }
            localFile.delete()
            created.uri.toString()
        } catch (_: Exception) {
            localFile.absolutePath
        }
    }

    private fun runDirectFileDownload(taskId: String, url: String, title: String, modeLabel: String) {
        val s = stringsFor(AppPrefs.language.value)
        updateTask(taskId) { it.copy(status = TaskStatus.DOWNLOADING, progress = 0f, speedText = "—", sizeText = "—") }
        refreshForegroundNotification()

        var connection: HttpURLConnection? = null
        try {
            val useCustom = !AppPrefs.customTreeUri.value.isNullOrBlank()
            val workDir = if (useCustom) File(cacheDir, "direct_${taskId.take(6)}").apply { mkdirs() } else AppPrefs.resolvePresetDirectory()
            val fileName = if (title.isNotBlank() && title != "Media") title else UrlUtils.guessFileNameFromUrl(url)
            val targetFile = File(workDir, fileName)

            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0")
                connect()
            }
            activeConnections[taskId] = connection

            val code = connection.responseCode
            if (code !in 200..299) throw RuntimeException("HTTP $code")

            val totalBytes = connection.contentLengthLong
            var downloadedBytes = 0L
            var smoothedSpeed = 0.0
            var lastSampleTime = System.currentTimeMillis()
            var lastSampleBytes = 0L
            var lastNotifTime = 0L

            connection.inputStream.use { input ->
                FileOutputStream(targetFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        if (cancelledIds.contains(taskId)) throw InterruptedException("Cancelled")
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read

                        val now = System.currentTimeMillis()
                        val dt = now - lastSampleTime
                        if (dt >= 450L) {
                            val instantSpeed = ((downloadedBytes - lastSampleBytes) * 1000.0) / dt
                            smoothedSpeed = if (smoothedSpeed <= 0.0) instantSpeed else (0.7 * smoothedSpeed + 0.3 * instantSpeed)
                            lastSampleTime = now
                            lastSampleBytes = downloadedBytes

                            val pct = if (totalBytes > 0L) (downloadedBytes * 100f / totalBytes).coerceIn(0f, 100f) else 0f
                            val speedStr = UrlUtils.formatSpeed(smoothedSpeed)
                            val sizeStr = if (totalBytes > 0L) {
                                "${UrlUtils.formatBytes(downloadedBytes)} / ${UrlUtils.formatBytes(totalBytes)}"
                            } else {
                                UrlUtils.formatBytes(downloadedBytes)
                            }

                            updateTask(taskId) { it.copy(progress = pct, speedText = speedStr, sizeText = sizeStr) }
                            if (now - lastNotifTime >= 800L) {
                                lastNotifTime = now
                                refreshForegroundNotification()
                            }
                        }
                    }
                }
            }

            val finalPath = if (useCustom) {
                moveToCustomFolderIfNeeded(targetFile)
            } else {
                MediaScannerConnection.scanFile(applicationContext, arrayOf(targetFile.absolutePath), null, null)
                targetFile.absolutePath
            }

            HistoryStore.addRecord(
                DownloadRecord(
                    title = fileName,
                    url = url,
                    modeLabel = modeLabel.ifBlank { s.badgeFile },
                    itemType = MediaItemType.FILE,
                    filePath = finalPath
                )
            )
            updateTask(taskId) {
                it.copy(status = TaskStatus.COMPLETED, progress = 100f, speedText = "—", sizeText = UrlUtils.formatBytes(downloadedBytes))
            }
            notifyCompleted(fileName, s.notifCompleted)
        } catch (e: Exception) {
            val cancelled = cancelledIds.contains(taskId) || e is InterruptedException
            updateTask(taskId) {
                it.copy(
                    status = if (cancelled) TaskStatus.CANCELLED else TaskStatus.FAILED,
                    speedText = "—",
                    errorSummary = if (cancelled) s.errCancelled else s.errDownloadFailed,
                    errorRaw = if (cancelled) null else e.localizedMessage
                )
            }
            if (!cancelled) notifyError(title, s.errDownloadFailed, s.notifFailed)
        } finally {
            activeConnections.remove(taskId)?.disconnect()
            cancelledIds.remove(taskId)
        }
    }

    private fun runMediaDownload(
        taskId: String,
        url: String,
        title: String,
        isAudio: Boolean,
        height: Int?,
        audioFormat: String,
        modeLabel: String,
        cachedInfoPath: String?
    ) {
        val s = stringsFor(AppPrefs.language.value)
        updateTask(taskId) { it.copy(status = TaskStatus.DOWNLOADING, progress = 0f, speedText = "—", sizeText = "—") }
        refreshForegroundNotification()

        try {
            val useCustom = !AppPrefs.customTreeUri.value.isNullOrBlank()
            val outputDir = if (useCustom) {
                File(cacheDir, "media_${taskId.take(6)}").apply { mkdirs() }
            } else {
                AppPrefs.resolvePresetDirectory()
            }
            val beforeFiles = outputDir.listFiles()?.map { it.absolutePath }?.toSet().orEmpty()
            val useCachedInfo = !cachedInfoPath.isNullOrBlank() && File(cachedInfoPath).exists()

            val request = if (useCachedInfo) {
                YoutubeDLRequest(emptyList()).apply { addOption("--load-info-json", cachedInfoPath!!) }
            } else {
                YoutubeDLRequest(url)
            }

            request.apply {
                addOption("--no-playlist")
                addOption("--no-mtime")
                addOption("--no-warnings")
                addOption("--no-check-certificates")
                addOption("--concurrent-fragments", "8")
                addOption("--buffer-size", "16K")
                addOption("-o", File(outputDir, "%(title).80B.%(ext)s").absolutePath)

                if (isAudio) {
                    addOption("-x")
                    addOption("--audio-format", audioFormat)
                    addOption("--audio-quality", "0")
                } else {
                    if (height != null) {
                        addOption("-f", "bestvideo[height<=${height}]+bestaudio/best[height<=${height}]/best")
                    } else {
                        addOption("-f", "bestvideo+bestaudio/best")
                    }
                    addOption("--merge-output-format", "mp4")
                }
            }

            val sizeRegex = Regex("""of\s+~?([\d.]+\s*[KMG]i?B)""", RegexOption.IGNORE_CASE)
            val speedRegex = Regex("""at\s+([\d.]+)\s*([KMG]i?B)/s""", RegexOption.IGNORE_CASE)
            var smoothedBytesPerSec = 0.0
            var lastTotalText = ""
            var lastNotifTime = 0L

            YoutubeDL.getInstance().execute(request, taskId) { progress, _, line ->
                val clamped = progress.coerceIn(0f, 100f)

                sizeRegex.find(line)?.groupValues?.getOrNull(1)?.let { total ->
                    lastTotalText = total.replace("iB", "B")
                }
                speedRegex.find(line)?.let { match ->
                    val num = match.groupValues[1].toDoubleOrNull() ?: 0.0
                    val unit = match.groupValues[2].uppercase(Locale.ROOT)
                    val bytesPerSec = when {
                        unit.startsWith("G") -> num * 1024 * 1024 * 1024
                        unit.startsWith("M") -> num * 1024 * 1024
                        unit.startsWith("K") -> num * 1024
                        else -> num
                    }
                    if (bytesPerSec > 0.0) {
                        smoothedBytesPerSec = if (smoothedBytesPerSec <= 0.0) bytesPerSec else (0.72 * smoothedBytesPerSec + 0.28 * bytesPerSec)
                    }
                }

                val speedStr = UrlUtils.formatSpeed(smoothedBytesPerSec)
                val sizeStr = if (lastTotalText.isNotBlank()) {
                    val totalBytes = parseSizeToBytes(lastTotalText)
                    if (totalBytes > 0) {
                        "${UrlUtils.formatBytes((totalBytes * (clamped / 100.0)).toLong())} / $lastTotalText"
                    } else lastTotalText
                } else "—"

                updateTask(taskId) { it.copy(progress = clamped, speedText = speedStr, sizeText = sizeStr) }

                val now = System.currentTimeMillis()
                if (now - lastNotifTime > 850L || clamped >= 100f) {
                    lastNotifTime = now
                    refreshForegroundNotification()
                }
            }

            val newFile = outputDir.listFiles()
                ?.filter { it.isFile && it.absolutePath !in beforeFiles }
                ?.maxByOrNull { it.lastModified() }
                ?: outputDir.listFiles()?.filter { it.isFile }?.maxByOrNull { it.lastModified() }

            val finalPath = if (newFile != null) {
                if (useCustom) moveToCustomFolderIfNeeded(newFile) else {
                    MediaScannerConnection.scanFile(applicationContext, arrayOf(newFile.absolutePath), null, null)
                    newFile.absolutePath
                }
            } else outputDir.absolutePath

            val displayTitle = if (title != "Media") title else (newFile?.nameWithoutExtension ?: title)

            HistoryStore.addRecord(
                DownloadRecord(
                    title = displayTitle,
                    url = url,
                    modeLabel = modeLabel,
                    itemType = if (isAudio) MediaItemType.AUDIO else MediaItemType.VIDEO,
                    filePath = finalPath
                )
            )
            updateTask(taskId) {
                it.copy(
                    title = displayTitle,
                    status = TaskStatus.COMPLETED,
                    progress = 100f,
                    speedText = "—",
                    sizeText = lastTotalText.ifBlank { "100%" }
                )
            }
            notifyCompleted(displayTitle, s.notifCompleted)
        } catch (e: Exception) {
            val raw = e.localizedMessage ?: "Download failed"
            val cancelled = cancelledIds.contains(taskId) ||
                raw.contains("cancel", ignoreCase = true) ||
                raw.contains("destroyed", ignoreCase = true)
            val summary = when {
                cancelled -> s.errCancelled
                raw.contains("login required", true) || raw.contains("rate-limit", true) -> s.errLoginRequired
                raw.contains("older than 90 days", true) -> s.errOutdatedEngine
                else -> s.errDownloadFailed
            }
            updateTask(taskId) {
                it.copy(
                    status = if (cancelled) TaskStatus.CANCELLED else TaskStatus.FAILED,
                    speedText = "—",
                    errorSummary = summary,
                    errorRaw = if (cancelled) null else raw
                )
            }
            if (!cancelled) notifyError(title, summary, s.notifFailed)
        } finally {
            cancelledIds.remove(taskId)
        }
    }

    private fun parseSizeToBytes(text: String): Long {
        return try {
            val cleaned = text.trim().uppercase(Locale.ROOT)
            val m = Regex("""([\d.]+)\s*([KMG])?B""").find(cleaned) ?: return 0L
            val num = m.groupValues[1].toDoubleOrNull() ?: return 0L
            val mult = when (m.groupValues[2]) {
                "G" -> 1024.0 * 1024.0 * 1024.0
                "M" -> 1024.0 * 1024.0
                "K" -> 1024.0
                else -> 1.0
            }
            (num * mult).toLong()
        } catch (_: Exception) { 0L }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val s = stringsFor(AppPrefs.language.value)
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, s.notifProgressChannel, NotificationManager.IMPORTANCE_LOW)
            )
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL_DONE, s.notifDoneChannel, NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
    }

    private fun notifyCompleted(title: String, header: String) {
        val openIntent = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java),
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
        const val ACTION_CLEAR_FINISHED = "com.taptech.mediasaver.CLEAR_FINISHED"

        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_URL = "extra_url"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_IS_DIRECT_FILE = "extra_is_direct_file"
        const val EXTRA_IS_AUDIO = "extra_is_audio"
        const val EXTRA_HEIGHT = "extra_height"
        const val EXTRA_AUDIO_FORMAT = "extra_audio_format"
        const val EXTRA_MODE_LABEL = "extra_mode_label"
        const val EXTRA_INFO_JSON_PATH = "extra_info_json_path"

        private const val MAX_CONCURRENT = 2
        private const val CHANNEL_PROGRESS = "mediasaver_progress"
        private const val CHANNEL_DONE = "mediasaver_done"
        private const val NOTIF_ID_PROGRESS = 1001
        private const val NOTIF_ID_RESULT = 2000

        private val _tasks = MutableStateFlow<List<DownloadTaskState>>(emptyList())
        val tasks: StateFlow<List<DownloadTaskState>> = _tasks.asStateFlow()

        fun dismissTask(taskId: String) {
            _tasks.update { list -> list.filterNot { it.id == taskId } }
        }
    }
}
