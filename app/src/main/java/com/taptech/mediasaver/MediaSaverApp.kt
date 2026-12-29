package com.taptech.mediasaver

import android.app.Application
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MediaSaverApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        HistoryStore.init(this)
        appScope.launch {
            try {
                YoutubeDL.getInstance().init(this@MediaSaverApp)
                FFmpeg.getInstance().init(this@MediaSaverApp)
                _engineReady.value = true
                _initError.value = null
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize yt-dlp/ffmpeg", e)
                _initError.value = e.localizedMessage ?: "تعذّر تهيئة محرك التحميل"
            }
        }
    }

    companion object {
        private const val TAG = "MediaSaverApp"
        private val _engineReady = MutableStateFlow(false)
        val engineReady = _engineReady.asStateFlow()

        private val _initError = MutableStateFlow<String?>(null)
        val initError = _initError.asStateFlow()
    }
}
