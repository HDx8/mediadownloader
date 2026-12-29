package com.taptech.mediasaver

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class MediaItemType { VIDEO, AUDIO, FILE }

data class DownloadRecord(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val url: String,
    val modeLabel: String,
    val itemType: MediaItemType = MediaItemType.VIDEO,
    val filePath: String, // filesystem path OR content:// URI
    val timestampMs: Long = System.currentTimeMillis()
)

object HistoryStore {
    private const val PREFS_NAME = "mediasaver_history"
    private const val KEY_ITEMS = "items_json"
    private const val MAX_ITEMS = 100

    private var prefs: android.content.SharedPreferences? = null
    private val _history = MutableStateFlow<List<DownloadRecord>>(emptyList())
    val history: StateFlow<List<DownloadRecord>> = _history.asStateFlow()

    fun init(context: Context) {
        if (prefs == null) {
            prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            _history.value = loadFromPrefs()
        }
    }

    fun addRecord(record: DownloadRecord) {
        val updated = (listOf(record) + _history.value).take(MAX_ITEMS)
        _history.value = updated
        saveToPrefs(updated)
    }

    fun removeRecord(id: String) {
        val updated = _history.value.filterNot { it.id == id }
        _history.value = updated
        saveToPrefs(updated)
    }

    fun clearAll() {
        _history.value = emptyList()
        saveToPrefs(emptyList())
    }

    private fun loadFromPrefs(): List<DownloadRecord> {
        val raw = prefs?.getString(KEY_ITEMS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val typeStr = obj.optString("itemType", "")
                    val mode = obj.optString("modeLabel", "MP4")
                    val resolvedType = when (typeStr) {
                        "AUDIO" -> MediaItemType.AUDIO
                        "FILE" -> MediaItemType.FILE
                        "VIDEO" -> MediaItemType.VIDEO
                        else -> if (obj.optBoolean("isAudio", false)) MediaItemType.AUDIO else MediaItemType.VIDEO
                    }
                    add(
                        DownloadRecord(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            title = obj.optString("title", "Media"),
                            url = obj.optString("url", ""),
                            modeLabel = mode,
                            itemType = resolvedType,
                            filePath = obj.optString("filePath", ""),
                            timestampMs = obj.optLong("timestampMs", System.currentTimeMillis())
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveToPrefs(items: List<DownloadRecord>) {
        val arr = JSONArray()
        items.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("id", rec.id)
                    put("title", rec.title)
                    put("url", rec.url)
                    put("modeLabel", rec.modeLabel)
                    put("itemType", rec.itemType.name)
                    put("filePath", rec.filePath)
                    put("timestampMs", rec.timestampMs)
                }
            )
        }
        prefs?.edit()?.putString(KEY_ITEMS, arr.toString())?.apply()
    }
}
