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
        AppPrefs.init(this)
        HistoryStore.init(this)

        appScope.launch {
            try {
                YoutubeDL.getInstance().init(this@MediaSaverApp)
                FFmpeg.getInstance().init(this@MediaSaverApp)
                _engineReady.value = true
                _initError.value = null

                // Permanently enabled silent update on every app launch
                _isAutoUpdating.value = true
                try {
                    YoutubeDL.getInstance().updateYoutubeDL(
                        this@MediaSaverApp,
                        YoutubeDL.UpdateChannel.NIGHTLY
                    )
                    AppPrefs.setLastUpdateMs(System.currentTimeMillis())
                } catch (e: Exception) {
                    Log.w(TAG, "Background engine update skipped/failed", e)
                } finally {
                    _isAutoUpdating.value = false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize yt-dlp/ffmpeg", e)
                _initError.value = e.localizedMessage ?: "Engine init failed"
            }
        }
    }

    companion object {
        private const val TAG = "MediaSaverApp"

        private val _engineReady = MutableStateFlow(false)
        val engineReady = _engineReady.asStateFlow()

        private val _isAutoUpdating = MutableStateFlow(false)
        val isAutoUpdating = _isAutoUpdating.asStateFlow()

        private val _initError = MutableStateFlow<String?>(null)
        val initError = _initError.asStateFlow()
    }
}
