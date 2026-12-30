package com.taptech.mediasaver

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

object AppPrefs {
    private const val PREFS_NAME = "mediasaver_settings"
    private const val KEY_AUTO_UPDATE = "auto_update_enabled"
    private const val KEY_LAST_UPDATE_MS = "last_engine_update_ms"
    private const val KEY_LANGUAGE = "app_language_code"
    private const val KEY_SAVE_PRESET = "save_folder_preset"
    private const val KEY_CUSTOM_TREE_URI = "save_custom_tree_uri"
    private const val KEY_CUSTOM_TREE_LABEL = "save_custom_tree_label"
    private const val KEY_SEGMENTS_COUNT = "idm_segments_count"
    private const val KEY_ADBLOCK_ENABLED = "browser_adblock_enabled"

    const val DEFAULT_PRESET = "Downloads/MediaSaver"
    val PRESET_FOLDERS = listOf(
        "Downloads/MediaSaver",
        "Downloads",
        "Movies/MediaSaver",
        "Music/MediaSaver"
    )

    private var prefs: android.content.SharedPreferences? = null

    private val _autoUpdateEnabled = MutableStateFlow(true)
    val autoUpdateEnabled: StateFlow<Boolean> = _autoUpdateEnabled.asStateFlow()

    private val _language = MutableStateFlow(AppLanguage.systemDefault())
    val language: StateFlow<AppLanguage> = _language.asStateFlow()

    private val _saveLocationLabel = MutableStateFlow(DEFAULT_PRESET)
    val saveLocationLabel: StateFlow<String> = _saveLocationLabel.asStateFlow()

    private val _customTreeUri = MutableStateFlow<String?>(null)
    val customTreeUri: StateFlow<String?> = _customTreeUri.asStateFlow()

    private val _savePreset = MutableStateFlow(DEFAULT_PRESET)
    val savePreset: StateFlow<String> = _savePreset.asStateFlow()

    private val _segmentsCount = MutableStateFlow(4)
    val segmentsCount: StateFlow<Int> = _segmentsCount.asStateFlow()

    private val _adBlockEnabled = MutableStateFlow(true)
    val adBlockEnabled: StateFlow<Boolean> = _adBlockEnabled.asStateFlow()

    fun init(context: Context) {
        if (prefs == null) {
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            _autoUpdateEnabled.value = sp.getBoolean(KEY_AUTO_UPDATE, true)
            val savedLang = sp.getString(KEY_LANGUAGE, null)
            _language.value = if (savedLang != null) AppLanguage.fromCode(savedLang) else AppLanguage.systemDefault()

            val preset = sp.getString(KEY_SAVE_PRESET, DEFAULT_PRESET) ?: DEFAULT_PRESET
            val customUri = sp.getString(KEY_CUSTOM_TREE_URI, null)
            val customLabel = sp.getString(KEY_CUSTOM_TREE_LABEL, null)
            _savePreset.value = preset
            _customTreeUri.value = customUri
            _saveLocationLabel.value = if (!customUri.isNullOrBlank() && !customLabel.isNullOrBlank()) {
                customLabel
            } else {
                preset
            }
            _segmentsCount.value = sp.getInt(KEY_SEGMENTS_COUNT, 4).coerceIn(1, 8)
            _adBlockEnabled.value = sp.getBoolean(KEY_ADBLOCK_ENABLED, true)
        }
    }

    fun setAutoUpdateEnabled(enabled: Boolean) {
        _autoUpdateEnabled.value = enabled
        prefs?.edit()?.putBoolean(KEY_AUTO_UPDATE, enabled)?.apply()
    }

    fun setLanguage(lang: AppLanguage) {
        _language.value = lang
        prefs?.edit()?.putString(KEY_LANGUAGE, lang.code)?.apply()
    }

    fun selectPresetFolder(preset: String) {
        _savePreset.value = preset
        _customTreeUri.value = null
        _saveLocationLabel.value = preset
        prefs?.edit()
            ?.putString(KEY_SAVE_PRESET, preset)
            ?.remove(KEY_CUSTOM_TREE_URI)
            ?.remove(KEY_CUSTOM_TREE_LABEL)
            ?.apply()
    }

    fun setCustomFolder(uriString: String, displayLabel: String) {
        _customTreeUri.value = uriString
        _saveLocationLabel.value = displayLabel
        prefs?.edit()
            ?.putString(KEY_CUSTOM_TREE_URI, uriString)
            ?.putString(KEY_CUSTOM_TREE_LABEL, displayLabel)
            ?.apply()
    }

    fun resolvePresetDirectory(preset: String = _savePreset.value): File {
        val dir = when (preset) {
            "Downloads" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            "Movies/MediaSaver" -> File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                "MediaSaver"
            )
            "Music/MediaSaver" -> File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                "MediaSaver"
            )
            else -> File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "MediaSaver"
            )
        }
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getLastUpdateMs(): Long = prefs?.getLong(KEY_LAST_UPDATE_MS, 0L) ?: 0L

    fun setSegmentsCount(count: Int) {
        val safe = count.coerceIn(1, 8)
        _segmentsCount.value = safe
        prefs?.edit()?.putInt(KEY_SEGMENTS_COUNT, safe)?.apply()
    }

    fun setAdBlockEnabled(enabled: Boolean) {
        _adBlockEnabled.value = enabled
        prefs?.edit()?.putBoolean(KEY_ADBLOCK_ENABLED, enabled)?.apply()
    }

    fun setLastUpdateMs(ms: Long) {
        prefs?.edit()?.putLong(KEY_LAST_UPDATE_MS, ms)?.apply()
    }
}
