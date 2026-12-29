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

enum class DownloadMode { VIDEO, AUDIO }

data class QualityOption(
    val label: String,
    val height: Int?
)

data class MediaInfoState(
    val title: String = "",
    val uploader: String = "",
    val durationSeconds: Int = 0,
    val qualities: List<QualityOption> = emptyList()
)

data class DownloaderUiState(
    val url: String = "",
    val isFetchingInfo: Boolean = false,
    val isUpdatingEngine: Boolean = false,
    val errorMessage: String? = null,
    val successMessage: String? = null,
    val mediaInfo: MediaInfoState? = null,
    val mode: DownloadMode = DownloadMode.VIDEO,
    val selectedQuality: QualityOption = QualityOption("أفضل جودة", null),
    val selectedAudioFormat: String = "mp3"
)

class DownloaderViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(DownloaderUiState())
    val uiState: StateFlow<DownloaderUiState> = _uiState.asStateFlow()

    val downloadState: StateFlow<DownloadProgressState> = DownloadService.state
    val history: StateFlow<List<DownloadRecord>> = HistoryStore.history

    private var lastFetchedUrl: String = ""
    private var autoFetchJob: Job? = null

    fun updateUrl(newUrl: String, fetchImmediately: Boolean = false) {
        val cleaned = newUrl.trim()
        val urlChanged = cleaned != _uiState.value.url.trim()
        _uiState.update {
            it.copy(
                url = newUrl,
                errorMessage = null,
                successMessage = null,
                mediaInfo = if (urlChanged) null else it.mediaInfo
            )
        }
        DownloadService.clearMessages()

        autoFetchJob?.cancel()
        if (cleaned.startsWith("http://") || cleaned.startsWith("https://")) {
            if (cleaned != lastFetchedUrl) {
                autoFetchJob = viewModelScope.launch {
                    if (!fetchImmediately) {
                        delay(700)
                    }
                    // انتظر لحظة إضافية إن كان المحرك ما يزال يتهيأ
                    var attempts = 0
                    while (!MediaSaverApp.engineReady.value && attempts < 20) {
                        delay(500)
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
        _uiState.update { it.copy(mode = mode, errorMessage = null, successMessage = null) }
    }

    fun selectQuality(option: QualityOption) {
        _uiState.update { it.copy(selectedQuality = option) }
    }

    fun selectAudioFormat(format: String) {
        _uiState.update { it.copy(selectedAudioFormat = format) }
    }

    fun fetchMediaInfo(isAuto: Boolean = false) {
        val rawUrl = _uiState.value.url.trim()
        if (rawUrl.isBlank()) {
            if (!isAuto) _uiState.update { it.copy(errorMessage = "الرجاء لصق رابط صالح أولاً") }
            return
        }
        if (!MediaSaverApp.engineReady.value) {
            if (!isAuto) _uiState.update { it.copy(errorMessage = "جاري تهيئة محرك التحميل، انتظر لحظات وأعد المحاولة") }
            return
        }

        lastFetchedUrl = rawUrl
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isFetchingInfo = true,
                    errorMessage = null,
                    successMessage = null
                )
            }

            try {
                val info = withContext(Dispatchers.IO) {
                    val request = YoutubeDLRequest(rawUrl)
                    request.addOption("--no-playlist")
                    YoutubeDL.getInstance().getInfo(request)
                }

                val heights = info.formats
                    ?.mapNotNull { it.height }
                    ?.filter { it in listOf(2160, 1440, 1080, 720, 480, 360, 240) }
                    ?.distinct()
                    ?.sortedDescending()
                    .orEmpty()

                val qualityOptions = buildList {
                    add(QualityOption("أفضل جودة", null))
                    if (heights.isNotEmpty()) {
                        heights.forEach { h -> add(QualityOption("${h}p", h)) }
                    } else {
                        listOf(1080, 720, 480, 360).forEach { h ->
                            add(QualityOption("${h}p", h))
                        }
                    }
                }

                _uiState.update {
                    it.copy(
                        isFetchingInfo = false,
                        mediaInfo = MediaInfoState(
                            title = info.title ?: "مقطع فيديو",
                            uploader = info.uploader ?: "",
                            durationSeconds = info.duration,
                            qualities = qualityOptions
                        ),
                        selectedQuality = qualityOptions.first()
                    )
                }
            } catch (e: Exception) {
                lastFetchedUrl = ""
                _uiState.update {
                    it.copy(
                        isFetchingInfo = false,
                        errorMessage = "تعذّر جلب الدقات تلقائياً: ${e.localizedMessage ?: "تحقق من الرابط أو حدّث المحرك"}"
                    )
                }
            }
        }
    }

    fun startBackgroundDownload() {
        val state = _uiState.value
        val rawUrl = state.url.trim()
        if (rawUrl.isBlank()) {
            _uiState.update { it.copy(errorMessage = "الرجاء إدخال رابط الوسائط أولاً") }
            return
        }
        if (!MediaSaverApp.engineReady.value) {
            _uiState.update { it.copy(errorMessage = "جاري تهيئة محرك التحميل، انتظر لحظات") }
            return
        }

        val isAudio = state.mode == DownloadMode.AUDIO
        val modeLabel = if (isAudio) {
            "صوت ${state.selectedAudioFormat.uppercase()}"
        } else {
            "فيديو ${state.selectedQuality.label}"
        }

        val intent = Intent(getApplication(), DownloadService::class.java).apply {
            action = DownloadService.ACTION_START
            putExtra(DownloadService.EXTRA_URL, rawUrl)
            putExtra(DownloadService.EXTRA_TITLE, state.mediaInfo?.title ?: "مقطع وسائط")
            putExtra(DownloadService.EXTRA_IS_AUDIO, isAudio)
            putExtra(DownloadService.EXTRA_HEIGHT, state.selectedQuality.height ?: -1)
            putExtra(DownloadService.EXTRA_AUDIO_FORMAT, state.selectedAudioFormat)
            putExtra(DownloadService.EXTRA_MODE_LABEL, modeLabel)
        }
        ContextCompat.startForegroundService(getApplication(), intent)
    }

    fun cancelDownload() {
        val intent = Intent(getApplication(), DownloadService::class.java).apply {
            action = DownloadService.ACTION_CANCEL
        }
        getApplication<Application>().startService(intent)
    }

    fun removeHistoryItem(id: String) {
        HistoryStore.removeRecord(id)
    }

    fun clearHistory() {
        HistoryStore.clearAll()
    }

    fun updateEngine() {
        if (!MediaSaverApp.engineReady.value) {
            _uiState.update { it.copy(errorMessage = "انتظر اكتمال التهيئة أولاً") }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isUpdatingEngine = true,
                    errorMessage = null,
                    successMessage = null
                )
            }
            try {
                val status = withContext(Dispatchers.IO) {
                    YoutubeDL.getInstance().updateYoutubeDL(
                        getApplication(),
                        YoutubeDL.UpdateChannel.NIGHTLY
                    )
                }
                _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        successMessage = "حالة تحديث المحرك: ${status?.name ?: "مكتمل"}"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        errorMessage = "تعذّر تحديث المحرك: ${e.localizedMessage ?: "خطأ في الاتصال"}"
                    )
                }
            }
        }
    }
}
