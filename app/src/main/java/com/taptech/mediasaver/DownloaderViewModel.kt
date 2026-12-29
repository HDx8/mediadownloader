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
    val isUpdatingEngine: Boolean = false,
    val errorSummary: String? = null,
    val errorRaw: String? = null,
    val successMessage: String? = null,
    val mediaInfo: MediaInfoState? = null,
    val mode: DownloadMode = DownloadMode.VIDEO,
    val selectedHeight: Int? = null,
    val selectedAudioFormat: String = "mp3"
)

class DownloaderViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(DownloaderUiState())
    val uiState: StateFlow<DownloaderUiState> = _uiState.asStateFlow()

    val tasks: StateFlow<List<DownloadTaskState>> = DownloadService.tasks
    val history: StateFlow<List<DownloadRecord>> = HistoryStore.history

    private var lastFetchedUrl: String = ""
    private var autoFetchJob: Job? = null

    fun updateUrl(newUrl: String, fetchImmediately: Boolean = false) {
        val cleaned = newUrl.trim()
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
                successMessage = null,
                mediaInfo = if (urlChanged) null else it.mediaInfo
            )
        }
        // queue keeps its own task messages

        autoFetchJob?.cancel()
        if (cleaned.startsWith("http://") || cleaned.startsWith("https://")) {
            if (isDirect) {
                // Probe real filename, extension badge, and file size via HEAD
                autoFetchJob = viewModelScope.launch {
                    if (!fetchImmediately) delay(400)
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
            } else if (cleaned != lastFetchedUrl) {
                autoFetchJob = viewModelScope.launch {
                    if (!fetchImmediately) delay(550)
                    // If unknown host, quickly check via HEAD if it's actually a direct file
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
                    while (!MediaSaverApp.engineReady.value && attempts < 25) {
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
        _uiState.update {
            it.copy(mode = mode, errorSummary = null, errorRaw = null, successMessage = null)
        }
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
        if (rawUrl.isBlank()) {
            if (!isAuto) _uiState.update { it.copy(errorSummary = s.errEmptyUrl, errorRaw = null) }
            return
        }
        if (UrlUtils.isDirectFileUrl(rawUrl)) return
        if (!MediaSaverApp.engineReady.value) {
            if (!isAuto) _uiState.update { it.copy(errorSummary = s.errEngineNotReady, errorRaw = null) }
            return
        }

        lastFetchedUrl = rawUrl
        viewModelScope.launch {
            _uiState.update {
                it.copy(isFetchingInfo = true, errorSummary = null, errorRaw = null, successMessage = null)
            }

            try {
                val (info, jsonPath) = withContext(Dispatchers.IO) {
                    val request = YoutubeDLRequest(rawUrl)
                    request.addOption("--no-playlist")
                    request.addOption("--no-warnings")
                    request.addOption("--no-check-certificates")
                    val fetched = YoutubeDL.getInstance().getInfo(request)

                    // Cache single-json to make Download click start instantaneously
                    var savedJsonPath: String? = null
                    try {
                        val jsonReq = YoutubeDLRequest(rawUrl)
                        jsonReq.addOption("--no-playlist")
                        jsonReq.addOption("--no-warnings")
                        jsonReq.addOption("--dump-single-json")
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
                _uiState.update {
                    it.copy(isFetchingInfo = false, errorSummary = summary, errorRaw = raw)
                }
            }
        }
    }

    fun startBackgroundDownload() {
        val s = stringsFor(AppPrefs.language.value)
        val state = _uiState.value
        val rawUrl = state.url.trim()
        if (rawUrl.isBlank()) {
            _uiState.update { it.copy(errorSummary = s.errEmptyUrl, errorRaw = null) }
            return
        }

        if (state.isDirectFile) {
            val intent = Intent(getApplication(), DownloadService::class.java).apply {
                action = DownloadService.ACTION_START
                putExtra(DownloadService.EXTRA_URL, rawUrl)
                putExtra(DownloadService.EXTRA_TITLE, state.directFileName.ifBlank { UrlUtils.guessFileNameFromUrl(rawUrl) })
                putExtra(DownloadService.EXTRA_IS_DIRECT_FILE, true)
                putExtra(DownloadService.EXTRA_MODE_LABEL, state.directFileTypeBadge.ifBlank { s.badgeFile })
            }
            ContextCompat.startForegroundService(getApplication(), intent)
            return
        }

        if (!MediaSaverApp.engineReady.value) {
            _uiState.update { it.copy(errorSummary = s.errEngineNotReady, errorRaw = null) }
            return
        }

        val isAudio = state.mode == DownloadMode.AUDIO
        val qualityLabel = if (state.selectedHeight != null) "${state.selectedHeight}p" else s.bestQuality
        val modeLabel = if (isAudio) {
            "${s.badgeAudio} ${state.selectedAudioFormat.uppercase()}"
        } else {
            "${s.badgeVideo} $qualityLabel"
        }

        val intent = Intent(getApplication(), DownloadService::class.java).apply {
            action = DownloadService.ACTION_START
            putExtra(DownloadService.EXTRA_URL, rawUrl)
            putExtra(DownloadService.EXTRA_TITLE, state.mediaInfo?.title ?: "Media")
            putExtra(DownloadService.EXTRA_IS_DIRECT_FILE, false)
            putExtra(DownloadService.EXTRA_IS_AUDIO, isAudio)
            putExtra(DownloadService.EXTRA_HEIGHT, state.selectedHeight ?: -1)
            putExtra(DownloadService.EXTRA_AUDIO_FORMAT, state.selectedAudioFormat)
            putExtra(DownloadService.EXTRA_MODE_LABEL, modeLabel)
            putExtra(DownloadService.EXTRA_INFO_JSON_PATH, state.mediaInfo?.cachedInfoJsonPath)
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

    fun updateEngineNow() {
        val s = stringsFor(AppPrefs.language.value)
        if (!MediaSaverApp.engineReady.value) {
            _uiState.update { it.copy(errorSummary = s.errEngineNotReady, errorRaw = null) }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(isUpdatingEngine = true, errorSummary = null, errorRaw = null, successMessage = null)
            }
            try {
                val status = withContext(Dispatchers.IO) {
                    YoutubeDL.getInstance().updateYoutubeDL(
                        getApplication(),
                        YoutubeDL.UpdateChannel.NIGHTLY
                    )
                }
                AppPrefs.setLastUpdateMs(System.currentTimeMillis())
                _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        successMessage = "${s.updateDonePrefix} ${status?.name ?: "OK"}"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        errorSummary = s.updateFailed,
                        errorRaw = e.localizedMessage
                    )
                }
            }
        }
    }
}
