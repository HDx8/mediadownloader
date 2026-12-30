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

enum class TaskStatus { QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELLED }
enum class ConflictPolicy { OVERWRITE, DUPLICATE }

data class DownloadTaskState(
    val id: String,
    val url: String,
    val title: String,
    val modeLabel: String,
    val isDirectFile: Boolean = false,
    val isAudio: Boolean = false,
    val height: Int? = null,
    val audioFormat: String = "mp3",
    val cachedInfoPath: String? = null,
    val conflictPolicy: ConflictPolicy = ConflictPolicy.DUPLICATE,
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
    private val pausedIds = ConcurrentHashMap.newKeySet<String>()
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
            ACTION_PAUSE -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return START_NOT_STICKY
                pausedIds.add(taskId)
                activeConnections.remove(taskId)?.disconnect()
                serviceScope.launch {
                    try {
                        YoutubeDL.getInstance().destroyProcessById(taskId)
                    } catch (_: Exception) { }
                }
                updateTask(taskId) { it.copy(status = TaskStatus.PAUSED, speedText = "—") }
                refreshForegroundNotification()
            }

            ACTION_RESUME -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return START_NOT_STICKY
                val task = _tasks.value.firstOrNull { it.id == taskId } ?: return START_NOT_STICKY
                if (task.status == TaskStatus.DOWNLOADING || task.status == TaskStatus.QUEUED) {
                    return START_NOT_STICKY
                }
                pausedIds.remove(taskId)
                cancelledIds.remove(taskId)
                updateTask(taskId) { it.copy(status = TaskStatus.QUEUED, errorSummary = null, errorRaw = null) }
                startForegroundSafely(buildSummaryNotification())
                enqueueTaskExecution(task)
            }

            ACTION_CANCEL -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return START_NOT_STICKY
                cancelledIds.add(taskId)
                pausedIds.remove(taskId)
                activeConnections.remove(taskId)?.disconnect()
                serviceScope.launch {
                    try {
                        YoutubeDL.getInstance().destroyProcessById(taskId)
                    } catch (_: Exception) { }
                }
                updateTask(taskId) { it.copy(status = TaskStatus.CANCELLED, speedText = "—") }
                refreshForegroundNotification()
                stopIfAllIdle()
            }

            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL).orEmpty().trim()
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Media" }
                val isDirectFile = intent.getBooleanExtra(EXTRA_IS_DIRECT_FILE, false)
                val isAudio = intent.getBooleanExtra(EXTRA_IS_AUDIO, false)
                val qualityHeight = intent.getIntExtra(EXTRA_HEIGHT, -1).takeIf { it > 0 }
                val audioFormat = intent.getStringExtra(EXTRA_AUDIO_FORMAT).orEmpty().ifBlank { "mp3" }
                val modeLabel = intent.getStringExtra(EXTRA_MODE_LABEL).orEmpty()
                val cachedInfoPath = intent.getStringExtra(EXTRA_INFO_JSON_PATH)
                val policyStr = intent.getStringExtra(EXTRA_CONFLICT_POLICY)
                val conflictPolicy = if (policyStr == ConflictPolicy.OVERWRITE.name) {
                    ConflictPolicy.OVERWRITE
                } else {
                    ConflictPolicy.DUPLICATE
                }

                if (url.isBlank()) return START_NOT_STICKY

                val taskId = UUID.randomUUID().toString()
                val newTask = DownloadTaskState(
                    id = taskId,
                    url = url,
                    title = title,
                    modeLabel = modeLabel,
                    isDirectFile = isDirectFile,
                    isAudio = isAudio,
                    height = qualityHeight,
                    audioFormat = audioFormat,
                    cachedInfoPath = cachedInfoPath,
                    conflictPolicy = conflictPolicy,
                    status = TaskStatus.QUEUED
                )
                _tasks.update { listOf(newTask) + it.take(24) }
                startForegroundSafely(buildSummaryNotification())
                enqueueTaskExecution(newTask)
            }
        }
        return START_NOT_STICKY
    }

    private fun enqueueTaskExecution(task: DownloadTaskState) {
        serviceScope.launch {
            concurrencyLimit.withPermit {
                if (cancelledIds.contains(task.id)) {
                    updateTask(task.id) { it.copy(status = TaskStatus.CANCELLED) }
                    return@withPermit
                }
                if (pausedIds.contains(task.id)) {
                    updateTask(task.id) { it.copy(status = TaskStatus.PAUSED) }
                    return@withPermit
                }
                if (task.isDirectFile) {
                    runDirectFileDownload(task)
                } else {
                    runMediaDownload(task)
                }
            }
            refreshForegroundNotification()
            stopIfAllIdle()
        }
    }

    private fun updateTask(taskId: String, transform: (DownloadTaskState) -> DownloadTaskState) {
        _tasks.update { list ->
            list.map { if (it.id == taskId) transform(it) else it }
        }
    }

    private fun stopIfAllIdle() {
        val hasActive = _tasks.value.any {
            it.status == TaskStatus.QUEUED ||
                it.status == TaskStatus.DOWNLOADING ||
                it.status == TaskStatus.PAUSED
        }
        if (!hasActive) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startForegroundSafely(notification: Notification) {
        try {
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
        } catch (_: Exception) {
            // If already foreground or OEM restricts startForeground transition, update notification directly
            notificationManager.notify(NOTIF_ID_PROGRESS, notification)
        }
    }

    private fun refreshForegroundNotification() {
        val running = _tasks.value.any { it.status == TaskStatus.QUEUED || it.status == TaskStatus.DOWNLOADING }
        if (running) {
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

        val title = if (active.size == 1) active.first().title else "${active.size + queued} • ${s.notifDownloading}"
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

    private fun resolveTargetFile(dir: File, rawName: String, policy: ConflictPolicy): File {
        val candidate = File(dir, rawName)
        if (!candidate.exists()) return candidate
        if (policy == ConflictPolicy.OVERWRITE) {
            candidate.delete()
            return candidate
        }
        val dot = rawName.lastIndexOf('.')
        val base = if (dot > 0) rawName.substring(0, dot) else rawName
        val ext = if (dot > 0) rawName.substring(dot) else ""
        var index = 1
        while (true) {
            val alt = File(dir, "$base ($index)$ext")
            if (!alt.exists()) return alt
            index++
        }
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

    private fun runDirectFileDownload(task: DownloadTaskState) {
        val s = stringsFor(AppPrefs.language.value)
        updateTask(task.id) { it.copy(status = TaskStatus.DOWNLOADING, speedText = "—") }
        refreshForegroundNotification()

        var connection: HttpURLConnection? = null
        try {
            val useCustom = !AppPrefs.customTreeUri.value.isNullOrBlank()
            val workDir = if (useCustom) File(cacheDir, "direct_resumable").apply { mkdirs() } else AppPrefs.resolvePresetDirectory()
            val rawName = if (task.title.isNotBlank() && task.title != "Media") task.title else UrlUtils.guessFileNameFromUrl(task.url)

            // IDM-style multi-connection segmented download when server supports Range
            val desiredSegments = AppPrefs.segmentsCount.value
            val segDir = File(workDir, "${task.id}_segs")
            val segProbe = if (desiredSegments > 1) SegmentedDownloader.probeRangeSupport(task.url) else RangeProbe(false, -1L)
            if (SegmentedDownloader.shouldUseSegmented(segProbe, desiredSegments)) {
                val finalFile = resolveTargetFile(workDir, rawName, task.conflictPolicy)
                var lastNotifTime = 0L
                val badge = task.modeLabel.ifBlank { s.badgeFile }
                updateTask(task.id) { it.copy(modeLabel = "$badge • ${desiredSegments}x") }

                val mergedBytes = SegmentedDownloader.downloadSegmented(
                    urlStr = task.url,
                    segDir = segDir,
                    finalFile = finalFile,
                    totalBytes = segProbe.totalBytes,
                    segments = desiredSegments,
                    isStopped = { pausedIds.contains(task.id) || cancelledIds.contains(task.id) },
                    isCancelled = { cancelledIds.contains(task.id) },
                    onProgress = { dl, total, spd ->
                        val pct = if (total > 0L) (dl * 100f / total).coerceIn(0f, 100f) else 0f
                        val speedStr = UrlUtils.formatSpeed(spd)
                        val sizeStr = "${UrlUtils.formatBytes(dl)} / ${UrlUtils.formatBytes(total)}"
                        updateTask(task.id) { it.copy(progress = pct, speedText = speedStr, sizeText = sizeStr) }
                        val now = System.currentTimeMillis()
                        if (now - lastNotifTime >= 900L) {
                            lastNotifTime = now
                            refreshForegroundNotification()
                        }
                    }
                )

                val finalPath = if (useCustom) {
                    moveToCustomFolderIfNeeded(finalFile)
                } else {
                    MediaScannerConnection.scanFile(applicationContext, arrayOf(finalFile.absolutePath), null, null)
                    finalFile.absolutePath
                }

                HistoryStore.addRecord(
                    DownloadRecord(
                        title = finalFile.name,
                        url = task.url,
                        modeLabel = "$badge • ${desiredSegments}x",
                        itemType = MediaItemType.FILE,
                        filePath = finalPath
                    )
                )
                updateTask(task.id) {
                    it.copy(
                        title = finalFile.name,
                        status = TaskStatus.COMPLETED,
                        progress = 100f,
                        speedText = "—",
                        sizeText = UrlUtils.formatBytes(mergedBytes)
                    )
                }
                notifyCompleted(finalFile.name, s.notifCompleted)
                return
            }

            val partFile = File(workDir, "${task.id}_$rawName.part")
            var existingBytes = if (partFile.exists()) partFile.length() else 0L

            connection = (URL(task.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0")
                if (existingBytes > 0L) {
                    setRequestProperty("Range", "bytes=$existingBytes-")
                }
                connect()
            }
            activeConnections[task.id] = connection

            val code = connection.responseCode
            val isResumed = (code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L)
            if (code !in 200..299) {
                throw RuntimeException("HTTP $code")
            }
            if (!isResumed) {
                existingBytes = 0L
            }

            val contentLen = connection.contentLengthLong
            val totalBytes = if (contentLen > 0L) existingBytes + contentLen else -1L
            var downloadedBytes = existingBytes

            // Rolling 2-second window for smooth, accurate speed
            var windowStart = System.currentTimeMillis()
            var windowBytes = 0L
            var smoothedSpeed = 0.0
            var lastNotifTime = 0L

            connection.inputStream.use { input ->
                FileOutputStream(partFile, isResumed).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        if (pausedIds.contains(task.id) || cancelledIds.contains(task.id)) {
                            throw InterruptedException("Stopped")
                        }
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read
                        windowBytes += read

                        val now = System.currentTimeMillis()
                        val dt = now - windowStart
                        if (dt >= 800L) {
                            val currentSpeed = (windowBytes * 1000.0) / dt
                            smoothedSpeed = if (smoothedSpeed <= 0.0) currentSpeed else (0.55 * smoothedSpeed + 0.45 * currentSpeed)
                            windowStart = now
                            windowBytes = 0L

                            val pct = if (totalBytes > 0L) (downloadedBytes * 100f / totalBytes).coerceIn(0f, 100f) else 0f
                            val speedStr = UrlUtils.formatSpeed(smoothedSpeed)
                            val sizeStr = if (totalBytes > 0L) {
                                "${UrlUtils.formatBytes(downloadedBytes)} / ${UrlUtils.formatBytes(totalBytes)}"
                            } else {
                                UrlUtils.formatBytes(downloadedBytes)
                            }
                            updateTask(task.id) { it.copy(progress = pct, speedText = speedStr, sizeText = sizeStr) }

                            if (now - lastNotifTime >= 900L) {
                                lastNotifTime = now
                                refreshForegroundNotification()
                            }
                        }
                    }
                }
            }

            val finalFile = resolveTargetFile(workDir, rawName, task.conflictPolicy)
            partFile.renameTo(finalFile)

            val finalPath = if (useCustom) {
                moveToCustomFolderIfNeeded(finalFile)
            } else {
                MediaScannerConnection.scanFile(applicationContext, arrayOf(finalFile.absolutePath), null, null)
                finalFile.absolutePath
            }

            HistoryStore.addRecord(
                DownloadRecord(
                    title = finalFile.name,
                    url = task.url,
                    modeLabel = task.modeLabel.ifBlank { s.badgeFile },
                    itemType = MediaItemType.FILE,
                    filePath = finalPath
                )
            )
            updateTask(task.id) {
                it.copy(
                    title = finalFile.name,
                    status = TaskStatus.COMPLETED,
                    progress = 100f,
                    speedText = "—",
                    sizeText = UrlUtils.formatBytes(downloadedBytes)
                )
            }
            notifyCompleted(finalFile.name, s.notifCompleted)
        } catch (e: Exception) {
            val isPaused = pausedIds.contains(task.id)
            val isCancelled = cancelledIds.contains(task.id)
            if (isCancelled) {
                // Clean up partial file on cancel
                val workDir = if (!AppPrefs.customTreeUri.value.isNullOrBlank()) File(cacheDir, "direct_resumable") else AppPrefs.resolvePresetDirectory()
                workDir.listFiles()?.filter { it.name.startsWith("${task.id}_") && it.name.endsWith(".part") }?.forEach { it.delete() }
                File(workDir, "${task.id}_segs").deleteRecursively()
            }
            updateTask(task.id) {
                it.copy(
                    status = when {
                        isPaused -> TaskStatus.PAUSED
                        isCancelled -> TaskStatus.CANCELLED
                        else -> TaskStatus.FAILED
                    },
                    speedText = "—",
                    errorSummary = if (!isPaused && !isCancelled) s.errDownloadFailed else null,
                    errorRaw = if (!isPaused && !isCancelled) e.localizedMessage else null
                )
            }
            if (!isPaused && !isCancelled) notifyError(task.title, s.errDownloadFailed, s.notifFailed)
        } finally {
            activeConnections.remove(task.id)?.disconnect()
            if (cancelledIds.contains(task.id)) cancelledIds.remove(task.id)
        }
    }

    private fun runMediaDownload(task: DownloadTaskState) {
        val s = stringsFor(AppPrefs.language.value)
        updateTask(task.id) { it.copy(status = TaskStatus.DOWNLOADING, speedText = "—") }
        refreshForegroundNotification()

        try {
            val useCustom = !AppPrefs.customTreeUri.value.isNullOrBlank()
            val outputDir = if (useCustom) {
                File(cacheDir, "media_${task.id.take(6)}").apply { mkdirs() }
            } else {
                AppPrefs.resolvePresetDirectory()
            }
            val beforeFiles = outputDir.listFiles()?.map { it.absolutePath }?.toSet().orEmpty()
            val useCachedInfo = !task.cachedInfoPath.isNullOrBlank() && File(task.cachedInfoPath).exists()

            val request = if (useCachedInfo) {
                YoutubeDLRequest(emptyList()).apply { addOption("--load-info-json", task.cachedInfoPath!!) }
            } else {
                YoutubeDLRequest(task.url)
            }

            // Duplicate naming strategy
            val extTemplate = if (task.isAudio) task.audioFormat else "mp4"
            val outputTemplate = if (task.conflictPolicy == ConflictPolicy.DUPLICATE) {
                val safeTitle = sanitizeFileName(task.title).take(70)
                val targetCheck = File(outputDir, "$safeTitle.$extTemplate")
                if (targetCheck.exists()) {
                    var idx = 1
                    while (File(outputDir, "$safeTitle ($idx).$extTemplate").exists()) idx++
                    File(outputDir, "$safeTitle ($idx).%(ext)s").absolutePath
                } else {
                    File(outputDir, "%(title).80B.%(ext)s").absolutePath
                }
            } else {
                File(outputDir, "%(title).80B.%(ext)s").absolutePath
            }

            request.apply {
                addOption("--no-playlist")
                addOption("--no-mtime")
                addOption("--no-warnings")
                addOption("--no-check-certificates")
                addOption("--continue") // Enable native resume of .part files
                addOption("--retries", "10")
                addOption("--fragment-retries", "10")
                addOption("--concurrent-fragments", "4") // Balanced for steady sustained speed without throttling
                addOption("--http-chunk-size", "10M")
                addOption("--buffer-size", "32K")
                if (task.conflictPolicy == ConflictPolicy.OVERWRITE) {
                    addOption("--force-overwrites")
                }
                addOption("-o", outputTemplate)

                if (task.isAudio) {
                    addOption("-x")
                    addOption("--audio-format", task.audioFormat)
                    addOption("--audio-quality", "0")
                } else {
                    if (task.height != null) {
                        addOption("-f", "bestvideo[height<=${task.height}]+bestaudio/best[height<=${task.height}]/best")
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

            YoutubeDL.getInstance().execute(request, task.id) { progress, _, line ->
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
                        smoothedBytesPerSec = if (smoothedBytesPerSec <= 0.0) bytesPerSec else (0.6 * smoothedBytesPerSec + 0.4 * bytesPerSec)
                    }
                }

                val speedStr = if (smoothedBytesPerSec > 0.0) UrlUtils.formatSpeed(smoothedBytesPerSec) else task.speedText
                val sizeStr = if (lastTotalText.isNotBlank()) {
                    val totalBytes = parseSizeToBytes(lastTotalText)
                    if (totalBytes > 0) {
                        "${UrlUtils.formatBytes((totalBytes * (clamped / 100.0)).toLong())} / $lastTotalText"
                    } else lastTotalText
                } else "—"

                updateTask(task.id) { it.copy(progress = clamped, speedText = speedStr, sizeText = sizeStr) }

                val now = System.currentTimeMillis()
                if (now - lastNotifTime > 900L || clamped >= 100f) {
                    lastNotifTime = now
                    refreshForegroundNotification()
                }
            }

            val newFile = outputDir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && it.absolutePath !in beforeFiles }
                ?.maxByOrNull { it.lastModified() }
                ?: outputDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }?.maxByOrNull { it.lastModified() }

            val finalPath = if (newFile != null) {
                if (useCustom) moveToCustomFolderIfNeeded(newFile) else {
                    MediaScannerConnection.scanFile(applicationContext, arrayOf(newFile.absolutePath), null, null)
                    newFile.absolutePath
                }
            } else outputDir.absolutePath

            val displayTitle = if (task.title != "Media") task.title else (newFile?.nameWithoutExtension ?: task.title)

            HistoryStore.addRecord(
                DownloadRecord(
                    title = displayTitle,
                    url = task.url,
                    modeLabel = task.modeLabel,
                    itemType = if (task.isAudio) MediaItemType.AUDIO else MediaItemType.VIDEO,
                    filePath = finalPath
                )
            )
            updateTask(task.id) {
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
            val isPaused = pausedIds.contains(task.id)
            val isCancelled = cancelledIds.contains(task.id)
            val summary = when {
                isPaused -> null
                isCancelled -> s.errCancelled
                raw.contains("login required", true) || raw.contains("rate-limit", true) -> s.errLoginRequired
                raw.contains("older than 90 days", true) -> s.errOutdatedEngine
                else -> s.errDownloadFailed
            }
            updateTask(task.id) {
                it.copy(
                    status = when {
                        isPaused -> TaskStatus.PAUSED
                        isCancelled -> TaskStatus.CANCELLED
                        else -> TaskStatus.FAILED
                    },
                    speedText = "—",
                    errorSummary = summary,
                    errorRaw = if (isPaused || isCancelled) null else raw
                )
            }
            if (!isPaused && !isCancelled) notifyError(task.title, summary ?: s.errDownloadFailed, s.notifFailed)
        } finally {
            if (cancelledIds.contains(task.id)) cancelledIds.remove(task.id)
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
        const val ACTION_PAUSE = "com.taptech.mediasaver.PAUSE_DOWNLOAD"
        const val ACTION_RESUME = "com.taptech.mediasaver.RESUME_DOWNLOAD"
        const val ACTION_CANCEL = "com.taptech.mediasaver.CANCEL_DOWNLOAD"

        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_URL = "extra_url"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_IS_DIRECT_FILE = "extra_is_direct_file"
        const val EXTRA_IS_AUDIO = "extra_is_audio"
        const val EXTRA_HEIGHT = "extra_height"
        const val EXTRA_AUDIO_FORMAT = "extra_audio_format"
        const val EXTRA_MODE_LABEL = "extra_mode_label"
        const val EXTRA_INFO_JSON_PATH = "extra_info_json_path"
        const val EXTRA_CONFLICT_POLICY = "extra_conflict_policy"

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

        fun sanitizeFileName(raw: String): String {
            return raw.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
        }
    }
}
