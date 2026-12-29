package com.taptech.mediasaver

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object AppPrefs {
    private const val PREFS_NAME = "mediasaver_settings"
    private const val KEY_AUTO_UPDATE = "auto_update_enabled"
    private const val KEY_LAST_UPDATE_MS = "last_engine_update_ms"
    private const val KEY_LANGUAGE = "app_language_code"

    private var prefs: android.content.SharedPreferences? = null

    private val _autoUpdateEnabled = MutableStateFlow(true)
    val autoUpdateEnabled: StateFlow<Boolean> = _autoUpdateEnabled.asStateFlow()

    private val _language = MutableStateFlow(AppLanguage.systemDefault())
    val language: StateFlow<AppLanguage> = _language.asStateFlow()

    fun init(context: Context) {
        if (prefs == null) {
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            _autoUpdateEnabled.value = sp.getBoolean(KEY_AUTO_UPDATE, true)
            val savedLang = sp.getString(KEY_LANGUAGE, null)
            _language.value = if (savedLang != null) {
                AppLanguage.fromCode(savedLang)
            } else {
                AppLanguage.systemDefault()
            }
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

    fun getLastUpdateMs(): Long = prefs?.getLong(KEY_LAST_UPDATE_MS, 0L) ?: 0L

    fun setLastUpdateMs(ms: Long) {
        prefs?.edit()?.putLong(KEY_LAST_UPDATE_MS, ms)?.apply()
    }
}
