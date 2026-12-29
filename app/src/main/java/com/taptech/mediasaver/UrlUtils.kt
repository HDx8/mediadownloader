package com.taptech.mediasaver

import android.webkit.MimeTypeMap
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.util.Locale

data class DirectFileMeta(
    val fileName: String,
    val extensionLabel: String, // e.g. PDF, ZIP, APK
    val totalBytes: Long,       // -1 if unknown
    val sizeText: String?       // e.g. "18.4 MB"
)

object UrlUtils {
    private val DIRECT_EXTENSIONS = setOf(
        "pdf", "zip", "rar", "7z", "tar", "gz", "apk", "xapk",
        "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "json", "xml",
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "svg",
        "iso", "epub", "mobi", "bin", "dmg", "exe", "msi"
    )

    private val KNOWN_MEDIA_HOSTS = listOf(
        "youtube.com", "youtu.be", "x.com", "twitter.com",
        "instagram.com", "tiktok.com", "facebook.com", "fb.watch",
        "reddit.com", "pinterest.com", "threads.net", "twitch.tv",
        "vimeo.com", "dailymotion.com", "soundcloud.com", "bandcamp.com",
        "snapchat.com", "kick.com", "rumble.com", "bilibili.com"
    )

    fun isKnownMediaHost(url: String): Boolean {
        return try {
            val host = URI(url.trim()).host?.lowercase(Locale.ROOT).orEmpty()
            KNOWN_MEDIA_HOSTS.any { host.contains(it) }
        } catch (_: Exception) {
            false
        }
    }

    fun isDirectFileUrl(url: String): Boolean {
        return try {
            if (isKnownMediaHost(url)) return false
            val path = URI(url.trim()).path?.lowercase(Locale.ROOT).orEmpty()
            val dot = path.lastIndexOf('.')
            if (dot in 1 until path.length - 1) {
                path.substring(dot + 1) in DIRECT_EXTENSIONS
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun extractExtension(fileName: String, contentType: String? = null): String {
        val extFromName = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extFromName.isNotBlank() && extFromName.length <= 5 && extFromName != fileName.lowercase(Locale.ROOT)) {
            return extFromName.uppercase(Locale.ROOT)
        }
        val cleanMime = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        val extFromMime = if (!cleanMime.isNullOrBlank()) {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(cleanMime)
        } else null
        return if (!extFromMime.isNullOrBlank()) extFromMime.uppercase(Locale.ROOT) else "FILE"
    }

    fun guessFileNameFromUrl(url: String): String {
        return try {
            val path = URI(url.trim()).path.orEmpty()
            val name = URLDecoder.decode(path.substringAfterLast('/'), "UTF-8").ifBlank { "downloaded_file" }
            name.replace(Regex("[^a-zA-Z0-9._\\-\\u0600-\\u06FF ]"), "_")
        } catch (_: Exception) {
            "downloaded_file"
        }
    }

    private fun parseContentDispositionFileName(header: String?): String? {
        if (header.isNullOrBlank()) return null
        // filename*=UTF-8''example.pdf
        Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(header)?.let {
            return try {
                URLDecoder.decode(it.groupValues[1].trim(), "UTF-8")
            } catch (_: Exception) {
                it.groupValues[1].trim()
            }
        }
        // filename="example.pdf" or filename=example.pdf
        Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(header)?.let {
            return it.groupValues[1].trim()
        }
        return null
    }

    /**
     * Quick HTTP HEAD probe to read real filename, file type badge, and file size before downloading.
     */
    fun probeDirectFile(url: String): DirectFileMeta? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url.trim()).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 7000
                readTimeout = 7000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0")
                connect()
            }
            val code = conn.responseCode
            if (code !in 200..399) return null

            val contentType = conn.contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val disposition = conn.getHeaderField("Content-Disposition")
            val contentLength = conn.contentLengthLong

            val isHtmlPage = contentType.contains("text/html")
            if (isHtmlPage && disposition.isNullOrBlank() && !isDirectFileUrl(url)) {
                return null
            }

            val rawName = parseContentDispositionFileName(disposition) ?: guessFileNameFromUrl(url)
            val extLabel = extractExtension(rawName, contentType)
            val finalName = if (rawName.contains('.')) {
                rawName
            } else if (extLabel != "FILE") {
                "${rawName}.${extLabel.lowercase(Locale.ROOT)}"
            } else {
                rawName
            }

            DirectFileMeta(
                fileName = finalName.replace(Regex("[^a-zA-Z0-9._\\-\\u0600-\\u06FF ]"), "_"),
                extensionLabel = extLabel,
                totalBytes = contentLength,
                sizeText = if (contentLength > 0L) formatBytes(contentLength) else null
            )
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> "%.2f GB".format(Locale.US, gb)
            mb >= 1.0 -> "%.1f MB".format(Locale.US, mb)
            else -> "%.0f KB".format(Locale.US, kb)
        }
    }

    fun formatSpeed(bytesPerSec: Double): String {
        if (bytesPerSec <= 0.0) return "—"
        val kb = bytesPerSec / 1024.0
        val mb = kb / 1024.0
        return when {
            mb >= 1.0 -> "%.1f MB/s".format(Locale.US, mb)
            else -> "%.0f KB/s".format(Locale.US, kb)
        }
    }
}
