package com.taptech.mediasaver

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

enum class DownloadMode { VIDEO, AUDIO }

data class QualityOption(
    val height: Int?,
    val approxSizeText: String? = null
)

data class MediaInfoState(
    val title: String = "",
    val uploader: String = "",
    val thumbnailUrl: String? = null,
    val durationSeconds: Int = 0,
    val qualities: List<QualityOption> = emptyList(),
    val cachedInfoJsonPath: String? = null
)

data class DownloaderUiState(
    val url: String = "",
    val isDirectFile: Boolean = false,
    val directFileName: String = "",
    val directFileTypeBadge: String = "",
    val directFileSizeText: String? = null,
    val isFetchingInfo: Boolean = false,
    val errorSummary: String? = null,
    val errorRaw: String? = null,
    val mediaInfo: MediaInfoState? = null,
    val mode: DownloadMode = DownloadMode.VIDEO,
    val selectedHeight: Int? = null,
    val selectedAudioFormat: String = "mp3",
    val pendingConflictFileName: String? = null,
    val incomingPack: LinkPack? = null,
    val showPackBuilder: Boolean = false,
    val packBuilderInitialItems: List<PackItem> = emptyList()
)

class DownloaderViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(DownloaderUiState())
    val uiState: StateFlow<DownloaderUiState> = _uiState.asStateFlow()

    val tasks: StateFlow<List<DownloadTaskState>> = DownloadService.tasks
    val history: StateFlow<List<DownloadRecord>> = HistoryStore.history

    private var lastFetchedUrl: String = ""
    private var autoFetchJob: Job? = null

    fun handleIncomingTextOrUri(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return false
        if (PackLinkCodec.containsPackLink(trimmed)) {
            val pack = PackLinkCodec.decodePack(trimmed)
            if (pack != null) {
                _uiState.update { it.copy(incomingPack = pack, errorSummary = null, errorRaw = null) }
                return true
            }
        }
        val urlRegex = Regex("https?://\\S+")
        val foundUrl = urlRegex.find(trimmed)?.value ?: trimmed
        updateUrl(foundUrl, fetchImmediately = true)
        return false
    }

    fun dismissIncomingPack() {
        _uiState.update { it.copy(incomingPack = null) }
    }

    fun openPackBuilder(prefillFromTasks: Boolean = false) {
        val initial = if (prefillFromTasks) {
            DownloadService.tasks.value
                .distinctBy { it.url }
                .map { PackItem(url = it.url, title = it.title, isDirectFile = it.isDirectFile) }
        } else {
            emptyList()
        }
        _uiState.update { it.copy(showPackBuilder = true, packBuilderInitialItems = initial) }
    }

    fun dismissPackBuilder() {
        _uiState.update { it.copy(showPackBuilder = false, packBuilderInitialItems = emptyList()) }
    }

    fun downloadPackItems(items: List<PackItem>) {
        if (items.isEmpty()) return
        val s = stringsFor(AppPrefs.language.value)
        var serviceAlreadyActive = DownloadService.tasks.value.any {
            it.status == TaskStatus.QUEUED || it.status == TaskStatus.DOWNLOADING
        }

        for (item in items) {
            val rawUrl = item.url.trim()
            if (rawUrl.isBlank()) continue
            val isDirect = item.isDirectFile || UrlUtils.isDirectFileUrl(rawUrl)
            val fallbackTitle = if (isDirect) {
                UrlUtils.guessFileNameFromUrl(rawUrl)
            } else {
                rawUrl.substringAfter("://").substringBefore("/").ifBlank { "Media" }
            }
            val title = item.title.ifBlank { fallbackTitle }
            val modeLabel = if (isDirect) {
                UrlUtils.extractExtension(fallbackTitle).ifBlank { s.badgeFile }
            } else {
                "${s.badgeVideo} ${s.bestQuality}"
            }

            val intent = Intent(getApplication(), DownloadService::class.java).apply {
                action = DownloadService.ACTION_START
                putExtra(DownloadService.EXTRA_URL, rawUrl)
                putExtra(DownloadService.EXTRA_TITLE, title)
                putExtra(DownloadService.EXTRA_IS_DIRECT_FILE, isDirect)
                putExtra(DownloadService.EXTRA_IS_AUDIO, false)
                putExtra(DownloadService.EXTRA_HEIGHT, -1)
                putExtra(DownloadService.EXTRA_AUDIO_FORMAT, "mp3")
                putExtra(DownloadService.EXTRA_MODE_LABEL, modeLabel)
                putExtra(DownloadService.EXTRA_CONFLICT_POLICY, ConflictPolicy.DUPLICATE.name)
            }

            if (serviceAlreadyActive) {
                getApplication<Application>().startService(intent)
            } else {
                ContextCompat.startForegroundService(getApplication(), intent)
                serviceAlreadyActive = true
            }
        }

        _uiState.update { it.copy(incomingPack = null, errorSummary = null, errorRaw = null) }
    }

    fun updateUrl(newUrl: String, fetchImmediately: Boolean = false) {
        val cleaned = newUrl.trim()
        if (PackLinkCodec.containsPackLink(cleaned)) {
            val pack = PackLinkCodec.decodePack(cleaned)
            if (pack != null) {
                autoFetchJob?.cancel()
                _uiState.update { it.copy(incomingPack = pack, errorSummary = null, errorRaw = null) }
                return
            }
        }
        val urlChanged = cleaned != _uiState.value.url.trim()
        val isDirect = (cleaned.startsWith("http://") || cleaned.startsWith("https://")) &&
            UrlUtils.isDirectFileUrl(cleaned)
        val guessedName = if (isDirect) UrlUtils.guessFileNameFromUrl(cleaned) else ""
        val guessedBadge = if (isDirect) UrlUtils.extractExtension(guessedName) else ""

        _uiState.update {
            it.copy(
                url = newUrl,
                isDirectFile = isDirect,
                directFileName = guessedName,
                directFileTypeBadge = guessedBadge,
                directFileSizeText = null,
                errorSummary = null,
                errorRaw = null,
                isFetchingInfo = if (urlChanged) false else it.isFetchingInfo,
                mediaInfo = if (urlChanged) null else it.mediaInfo
            )
        }

        autoFetchJob?.cancel()
        if (cleaned.startsWith("http://") || cleaned.startsWith("https://")) {
            if (isDirect) {
                autoFetchJob = viewModelScope.launch {
                    if (!fetchImmediately) delay(350)
                    val meta = withContext(Dispatchers.IO) { UrlUtils.probeDirectFile(cleaned) }
                    if (meta != null) {
                        _uiState.update {
                            it.copy(
                                isDirectFile = true,
                                directFileName = meta.fileName,
                                directFileTypeBadge = meta.extensionLabel,
                                directFileSizeText = meta.sizeText
                            )
                        }
                    }
                }
            } else if (cleaned != lastFetchedUrl || urlChanged) {
                autoFetchJob = viewModelScope.launch {
                    if (!fetchImmediately) delay(500)
                    if (!UrlUtils.isKnownMediaHost(cleaned)) {
                        val meta = withContext(Dispatchers.IO) { UrlUtils.probeDirectFile(cleaned) }
                        if (meta != null) {
                            _uiState.update {
                                it.copy(
                                    isDirectFile = true,
                                    directFileName = meta.fileName,
                                    directFileTypeBadge = meta.extensionLabel,
                                    directFileSizeText = meta.sizeText
                                )
                            }
                            return@launch
                        }
                    }
                    var attempts = 0
                    while (!MediaSaverApp.engineReady.value && attempts < 20) {
                        delay(400)
                        attempts++
                    }
                    if (MediaSaverApp.engineReady.value) {
                        fetchMediaInfo(isAuto = true)
                    }
                }
            }
        }
    }

    fun setMode(mode: DownloadMode) {
        _uiState.update { it.copy(mode = mode, errorSummary = null, errorRaw = null) }
    }

    fun selectHeight(height: Int?) {
        _uiState.update { it.copy(selectedHeight = height) }
    }

    fun selectAudioFormat(format: String) {
        _uiState.update { it.copy(selectedAudioFormat = format) }
    }

    private fun formatSize(bytes: Long?): String? {
        if (bytes == null || bytes <= 0L) return null
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1000) "%.1f GB".format(Locale.US, mb / 1024.0) else "%.0f MB".format(Locale.US, mb)
    }

    fun fetchMediaInfo(isAuto: Boolean = false) {
        val s = stringsFor(AppPrefs.language.value)
        val rawUrl = _uiState.value.url.trim()
        if (rawUrl.isBlank() || UrlUtils.isDirectFileUrl(rawUrl)) return
        if (!MediaSaverApp.engineReady.value) {
            if (!isAuto) _uiState.update { it.copy(errorSummary = s.errEngineNotReady, errorRaw = null) }
            return
        }

        lastFetchedUrl = rawUrl
        viewModelScope.launch {
            _uiState.update { it.copy(isFetchingInfo = true, errorSummary = null, errorRaw = null) }
            try {
                val (info, jsonPath) = withContext(Dispatchers.IO) {
                    val request = YoutubeDLRequest(rawUrl).apply {
                        addOption("--no-playlist")
                        addOption("--no-warnings")
                        addOption("--no-check-certificates")
                    }
                    val fetched = YoutubeDL.getInstance().getInfo(request)

                    var savedJsonPath: String? = null
                    try {
                        val jsonReq = YoutubeDLRequest(rawUrl).apply {
                            addOption("--no-playlist")
                            addOption("--no-warnings")
                            addOption("--dump-single-json")
                        }
                        val response = YoutubeDL.getInstance().execute(jsonReq)
                        if (response.out.isNotBlank()) {
                            val cacheFile = File(getApplication<Application>().cacheDir, "info_${rawUrl.hashCode()}.json")
                            cacheFile.writeText(response.out)
                            savedJsonPath = cacheFile.absolutePath
                        }
                    } catch (_: Exception) {
                        savedJsonPath = null
                    }
                    Pair(fetched, savedJsonPath)
                }

                val targetHeights = listOf(2160, 1440, 1080, 720, 480, 360, 240)
                val formats = info.formats.orEmpty()
                val bestAudioBytes = formats
                    .filter { it.vcodec == "none" && (it.fileSize > 0 || it.fileSizeApproximate > 0) }
                    .maxOfOrNull { if (it.fileSize > 0) it.fileSize else it.fileSizeApproximate }
                    ?: 0L

                val qualityMap = linkedMapOf<Int, Long?>()
                for (h in targetHeights) {
                    val matching = formats.filter { it.height == h }
                    if (matching.isNotEmpty()) {
                        val bestSize = matching.mapNotNull { fmt ->
                            val sz = when {
                                fmt.fileSize > 0 -> fmt.fileSize
                                fmt.fileSizeApproximate > 0 -> fmt.fileSizeApproximate
                                else -> null
                            }
                            if (sz != null && fmt.acodec == "none") sz + bestAudioBytes else sz
                        }.maxOrNull()
                        qualityMap[h] = bestSize
                    }
                }

                val qualityOptions = buildList {
                    add(QualityOption(null, null))
                    if (qualityMap.isNotEmpty()) {
                        qualityMap.forEach { (h, sz) -> add(QualityOption(h, formatSize(sz))) }
                    } else {
                        listOf(1080, 720, 480, 360).forEach { h -> add(QualityOption(h, null)) }
                    }
                }

                _uiState.update {
                    it.copy(
                        isFetchingInfo = false,
                        mediaInfo = MediaInfoState(
                            title = info.title ?: "Media",
                            uploader = info.uploader ?: "",
                            thumbnailUrl = info.thumbnail?.takeIf { u -> u.isNotBlank() },
                            durationSeconds = info.duration,
                            qualities = qualityOptions,
                            cachedInfoJsonPath = jsonPath
                        ),
                        selectedHeight = qualityOptions.drop(1).firstOrNull()?.height
                    )
                }
            } catch (e: Exception) {
                lastFetchedUrl = ""
                val raw = e.localizedMessage ?: "Fetch error"
                val summary = when {
                    raw.contains("login required", true) || raw.contains("rate-limit", true) -> s.errLoginRequired
                    raw.contains("older than 90 days", true) -> s.errOutdatedEngine
                    else -> s.errFetchFailed
                }
                _uiState.update { it.copy(isFetchingInfo = false, errorSummary = summary, errorRaw = raw) }
            }
        }
    }

    /**
     * Checks if a file with the same name already exists in the default save folder.
     * If it exists, shows a Replace / Save Duplicate / Cancel dialog.
     */
    fun onDownloadClicked() {
        val state = _uiState.value
        val s = stringsFor(AppPrefs.language.value)
        val rawUrl = state.url.trim()
        if (rawUrl.isBlank()) {
            _uiState.update { it.copy(errorSummary = s.errEmptyUrl, errorRaw = null) }
            return
        }

        val checkExistingName: String? = if (AppPrefs.customTreeUri.value.isNullOrBlank()) {
            val dir = AppPrefs.resolvePresetDirectory()
            if (state.isDirectFile) {
                val fn = state.directFileName.ifBlank { UrlUtils.guessFileNameFromUrl(rawUrl) }
                if (File(dir, fn).exists()) fn else null
            } else {
                val infoTitle = state.mediaInfo?.title
                if (!infoTitle.isNullOrBlank()) {
                    val safe = DownloadService.sanitizeFileName(infoTitle).take(70)
                    val ext = if (state.mode == DownloadMode.AUDIO) state.selectedAudioFormat else "mp4"
                    val match = dir.listFiles()?.firstOrNull {
                        it.isFile && (it.name.equals("$safe.$ext", true) || it.nameWithoutExtension.startsWith(safe.take(40), true))
                    }
                    match?.name
                } else null
            }
        } else null

        if (checkExistingName != null) {
            _uiState.update { it.copy(pendingConflictFileName = checkExistingName) }
        } else {
            startDownloadWithPolicy(ConflictPolicy.DUPLICATE)
        }
    }

    fun dismissConflictDialog() {
        _uiState.update { it.copy(pendingConflictFileName = null) }
    }

    fun resolveConflictAndDownload(policy: ConflictPolicy) {
        _uiState.update { it.copy(pendingConflictFileName = null) }
        startDownloadWithPolicy(policy)
    }

    private fun startDownloadWithPolicy(policy: ConflictPolicy) {
        val s = stringsFor(AppPrefs.language.value)
        val state = _uiState.value
        val rawUrl = state.url.trim()
        if (rawUrl.isBlank()) return

        val intent = if (state.isDirectFile) {
            Intent(getApplication(), DownloadService::class.java).apply {
                action = DownloadService.ACTION_START
                putExtra(DownloadService.EXTRA_URL, rawUrl)
                putExtra(DownloadService.EXTRA_TITLE, state.directFileName.ifBlank { UrlUtils.guessFileNameFromUrl(rawUrl) })
                putExtra(DownloadService.EXTRA_IS_DIRECT_FILE, true)
                putExtra(DownloadService.EXTRA_MODE_LABEL, state.directFileTypeBadge.ifBlank { s.badgeFile })
                putExtra(DownloadService.EXTRA_CONFLICT_POLICY, policy.name)
            }
        } else {
            val isAudio = state.mode == DownloadMode.AUDIO
            val qualityLabel = if (state.selectedHeight != null) "${state.selectedHeight}p" else s.bestQuality
            val modeLabel = if (isAudio) {
                "${s.badgeAudio} ${state.selectedAudioFormat.uppercase()}"
            } else {
                "${s.badgeVideo} $qualityLabel"
            }
            Intent(getApplication(), DownloadService::class.java).apply {
                action = DownloadService.ACTION_START
                putExtra(DownloadService.EXTRA_URL, rawUrl)
                putExtra(DownloadService.EXTRA_TITLE, state.mediaInfo?.title ?: "Media")
                putExtra(DownloadService.EXTRA_IS_DIRECT_FILE, false)
                putExtra(DownloadService.EXTRA_IS_AUDIO, isAudio)
                putExtra(DownloadService.EXTRA_HEIGHT, state.selectedHeight ?: -1)
                putExtra(DownloadService.EXTRA_AUDIO_FORMAT, state.selectedAudioFormat)
                putExtra(DownloadService.EXTRA_MODE_LABEL, modeLabel)
                putExtra(DownloadService.EXTRA_INFO_JSON_PATH, state.mediaInfo?.cachedInfoJsonPath)
                putExtra(DownloadService.EXTRA_CONFLICT_POLICY, policy.name)
            }
        }

        // Always allow adding another download cleanly whether service is idle or already running
        val hasRunning = tasks.value.any { it.status == TaskStatus.DOWNLOADING || it.status == TaskStatus.QUEUED }
        if (hasRunning) {
            getApplication<Application>().startService(intent)
        } else {
            ContextCompat.startForegroundService(getApplication(), intent)
        }

        // Clear URL bar after queuing so the user can immediately paste the next link
        _uiState.update {
            it.copy(
                url = "",
                isDirectFile = false,
                directFileName = "",
                directFileTypeBadge = "",
                directFileSizeText = null,
                mediaInfo = null,
                errorSummary = null,
                errorRaw = null
            )
        }
        lastFetchedUrl = ""
    }

    fun pauseTask(taskId: String) {
        val intent = Intent(getApplication(), DownloadService::class.java).apply {
            action = DownloadService.ACTION_PAUSE
            putExtra(DownloadService.EXTRA_TASK_ID, taskId)
        }
        getApplication<Application>().startService(intent)
    }

    fun resumeTask(taskId: String) {
        val intent = Intent(getApplication(), DownloadService::class.java).apply {
            action = DownloadService.ACTION_RESUME
            putExtra(DownloadService.EXTRA_TASK_ID, taskId)
        }
        ContextCompat.startForegroundService(getApplication(), intent)
    }

    fun cancelTask(taskId: String) {
        val intent = Intent(getApplication(), DownloadService::class.java).apply {
            action = DownloadService.ACTION_CANCEL
            putExtra(DownloadService.EXTRA_TASK_ID, taskId)
        }
        getApplication<Application>().startService(intent)
    }

    fun dismissTask(taskId: String) = DownloadService.dismissTask(taskId)
    fun removeHistoryItem(id: String) = HistoryStore.removeRecord(id)
    fun clearHistory() = HistoryStore.clearAll()
}
