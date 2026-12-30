package com.taptech.mediasaver

import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class PackItem(
    val url: String,
    val title: String = "",
    val isDirectFile: Boolean = false
)

data class LinkPack(
    val name: String = "",
    val items: List<PackItem> = emptyList()
)

object PackLinkCodec {
    const val SCHEME_PREFIX = "thunder://pack?data="
    private val PACK_REGEX = Regex("""thunder://pack\?data=[A-Za-z0-9\-_=]+""", RegexOption.IGNORE_CASE)
    private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

    fun containsPackLink(text: String): Boolean {
        return PACK_REGEX.containsMatchIn(text)
    }

    fun extractPackLink(text: String): String? {
        return PACK_REGEX.find(text)?.value
    }

    fun extractWebUrls(text: String): List<String> {
        return URL_REGEX.findAll(text)
            .map { it.value.trim().trimEnd(',', ';', ')', ']') }
            .filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
            .distinct()
            .toList()
    }

    fun encodePack(pack: LinkPack): String {
        val root = JSONObject()
        root.put("v", 1)
        if (pack.name.isNotBlank()) {
            root.put("n", pack.name.trim().take(80))
        }
        val arr = JSONArray()
        for (item in pack.items) {
            val cleanedUrl = item.url.trim()
            if (cleanedUrl.isBlank()) continue
            val obj = JSONObject()
            obj.put("u", cleanedUrl)
            if (item.title.isNotBlank()) {
                obj.put("t", item.title.trim().take(100))
            }
            if (item.isDirectFile) {
                obj.put("d", true)
            }
            arr.put(obj)
        }
        root.put("items", arr)

        val rawBytes = root.toString().toByteArray(Charsets.UTF_8)
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { gzip ->
            gzip.write(rawBytes)
        }
        val encoded = Base64.encodeToString(
            bos.toByteArray(),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return SCHEME_PREFIX + encoded
    }

    fun decodePack(rawInput: String): LinkPack? {
        return try {
            val trimmed = rawInput.trim()
            val packUrl = extractPackLink(trimmed) ?: return null
            val dataParam = Uri.parse(packUrl).getQueryParameter("data")
                ?: packUrl.substringAfter("data=", "").ifBlank { return null }

            val bytes = Base64.decode(dataParam, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            if (bytes.isEmpty()) return null

            val jsonText = if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes().toString(Charsets.UTF_8) }
            } else {
                bytes.toString(Charsets.UTF_8)
            }

            val root = JSONObject(jsonText)
            val name = root.optString("n", "").trim()
            val arr = root.optJSONArray("items") ?: return null
            val items = mutableListOf<PackItem>()
            val seen = mutableSetOf<String>()

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("u", "").trim()
                if (!(url.startsWith("http://", true) || url.startsWith("https://", true))) continue
                if (!seen.add(url)) continue
                val explicitTitle = obj.optString("t", "").trim()
                val isDirect = if (obj.has("d")) obj.optBoolean("d", false) else UrlUtils.isDirectFileUrl(url)
                items.add(PackItem(url = url, title = explicitTitle, isDirectFile = isDirect))
            }

            if (items.isEmpty()) null else LinkPack(name = name, items = items)
        } catch (_: Exception) {
            null
        }
    }
}
