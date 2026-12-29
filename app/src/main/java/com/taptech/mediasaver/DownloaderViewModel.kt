package com.taptech.mediasaver

import android.app.Application
import android.media.MediaScannerConnection
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class DownloadMode { VIDEO, AUDIO }

data class QualityOption(
    val label: String,
    val height: Int? // null = best available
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
    val isDownloading: Boolean = false,
    val isUpdatingEngine: Boolean = false,
    val progress: Float = 0f,
    val statusMessage: String = "جاهز لاستقبال رابط الفيديو",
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

    private var currentProcessId: String? = null

    fun updateUrl(newUrl: String) {
        _uiState.update {
            it.copy(
                url = newUrl,
                errorMessage = null,
                successMessage = null
            )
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

    fun fetchMediaInfo() {
        val rawUrl = _uiState.value.url.trim()
        if (rawUrl.isBlank()) {
            _uiState.update { it.copy(errorMessage = "الرجاء لصق رابط صالح أولاً") }
            return
        }
        if (!MediaSaverApp.engineReady.value) {
            _uiState.update { it.copy(errorMessage = "جاري تهيئة محرك التحميل، انتظر لحظات وأعد المحاولة") }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isFetchingInfo = true,
                    errorMessage = null,
                    successMessage = null,
                    statusMessage = "جاري قراءة معلومات المقطع والدقات المتاحة..."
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
                        selectedQuality = qualityOptions.first(),
                        statusMessage = "تم جلب المعلومات! اختر الجودة ثم اضغط تحميل"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isFetchingInfo = false,
                        errorMessage = "تعذّر جلب معلومات الرابط: ${e.localizedMessage ?: "تحقق من الرابط أو حدّث المحرك"}",
                        statusMessage = "حدث خطأ أثناء الفحص"
                    )
                }
            }
        }
    }

    fun startDownload() {
        val state = _uiState.value
        val rawUrl = state.url.trim()
        if (rawUrl.isBlank()) {
            _uiState.update { it.copy(errorMessage = "الرجاء إدخال رابط الوسائط أولاً") }
            return
        }
        if (!MediaSaverApp.engineReady.value) {
            _uiState.update { it.copy(errorMessage = "جاري تهيئة محرك التحميل، انتظر لحظات وأعد المحاولة") }
            return
        }

        val processId = UUID.randomUUID().toString()
        currentProcessId = processId

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDownloading = true,
                    progress = 0f,
                    errorMessage = null,
                    successMessage = null,
                    statusMessage = "جاري بدء التحميل..."
                )
            }

            try {
                val outputDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "MediaSaver"
                ).apply { if (!exists()) mkdirs() }

                val request = YoutubeDLRequest(rawUrl).apply {
                    addOption("--no-playlist")
                    addOption("--no-mtime")
                    addOption("-o", File(outputDir, "%(title).80B.%(ext)s").absolutePath)

                    if (state.mode == DownloadMode.AUDIO) {
                        addOption("-x")
                        addOption("--audio-format", state.selectedAudioFormat)
                        addOption("--audio-quality", "0")
                    } else {
                        val height = state.selectedQuality.height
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

                withContext(Dispatchers.IO) {
                    YoutubeDL.getInstance().execute(request, processId) { progress, _, line ->
                        _uiState.update {
                            it.copy(
                                progress = progress.coerceIn(0f, 100f),
                                statusMessage = if (line.isNotBlank()) line.take(90) else "جاري التحميل..."
                            )
                        }
                    }
                }

                // تحديث المعرض ومدير الملفات ليظهر الملف الجديد فوراً
                MediaScannerConnection.scanFile(
                    getApplication(),
                    arrayOf(outputDir.absolutePath),
                    null,
                    null
                )

                _uiState.update {
                    it.copy(
                        isDownloading = false,
                        progress = 100f,
                        successMessage = "تم الحفظ في مجلد: Downloads/MediaSaver",
                        statusMessage = "اكتمل التحميل بنجاح"
                    )
                }
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "فشل التحميل"
                _uiState.update {
                    it.copy(
                        isDownloading = false,
                        progress = 0f,
                        errorMessage = if (msg.contains("cancel", ignoreCase = true)) {
                            "تم إلغاء التحميل"
                        } else {
                            "خطأ أثناء التحميل: $msg"
                        },
                        statusMessage = "توقفت العملية"
                    )
                }
            } finally {
                currentProcessId = null
            }
        }
    }

    fun cancelDownload() {
        val pid = currentProcessId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            YoutubeDL.getInstance().destroyProcessById(pid)
        }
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
                    successMessage = null,
                    statusMessage = "جاري تحديث محرك yt-dlp..."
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
                        successMessage = "حالة تحديث المحرك: ${status?.name ?: "مكتمل"}",
                        statusMessage = "المحرك محدث وجاهز"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        errorMessage = "تعذّر تحديث المحرك: ${e.localizedMessage ?: "خطأ في الاتصال"}",
                        statusMessage = "فشل التحديث"
                    )
                }
            }
        }
    }
}
