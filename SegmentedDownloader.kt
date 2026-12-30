package com.taptech.mediasaver

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class FileProbeInfo(
    val contentLength: Long,
    val supportsRange: Boolean,
    val contentType: String?,
    val fileName: String?
)

class SegmentedDownloader(
    private val maxThreads: Int = 32,
    private val minChunkBytes: Long = 256 * 1024L
) {
    private val isCancelled = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)

    fun cancel() { isCancelled.set(true) }
    fun pause() { isPaused.set(true) }

    fun getOptimalThreadCount(contentLength: Long, supportsRange: Boolean): Int {
        if (!supportsRange || contentLength <= minChunkBytes) return 1
        val calculated = (contentLength / minChunkBytes).toInt()
        return when {
            contentLength >= 200L * 1024 * 1024 -> minOf(maxThreads, 32, calculated)
            contentLength >= 50L * 1024 * 1024 -> minOf(maxThreads, 16, calculated)
            contentLength >= 10L * 1024 * 1024 -> minOf(maxThreads, 8, calculated)
            else -> minOf(maxThreads, 4, calculated).coerceAtLeast(1)
        }
    }

    suspend fun probeFile(urlString: String, headers: Map<String, String> = emptyMap()): FileProbeInfo =
        withContext(Dispatchers.IO) {
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 10_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                conn.connect()
                val length = conn.contentLengthLong
                val acceptRanges = conn.getHeaderField("Accept-Ranges")
                val supportsRange = acceptRanges?.contains("bytes", ignoreCase = true) == true
                val disposition = conn.getHeaderField("Content-Disposition")
                val name = disposition?.substringAfter("filename=", "")?.trim('"', ' ')?.takeIf { it.isNotEmpty() }
                FileProbeInfo(length, supportsRange, conn.contentType, name)
            } finally {
                conn.disconnect()
            }
        }

    suspend fun download(
        urlString: String,
        outputFile: File,
        headers: Map<String, String> = emptyMap(),
        onProgress: (downloadedBytes: Long, totalBytes: Long, threadsUsed: Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            isCancelled.set(false)
            isPaused.set(false)

            val probe = probeFile(urlString, headers)
            val totalLength = probe.contentLength
            val threads = getOptimalThreadCount(totalLength, probe.supportsRange)

            if (threads <= 1 || totalLength <= 0L) {
                downloadSingleStream(urlString, outputFile, totalLength, headers, onProgress)
                return@withContext Result.success(outputFile)
            }

            val partDir = File(outputFile.parentFile, "${outputFile.name}.parts").apply { mkdirs() }
            val chunkSize = totalLength / threads
            val totalDownloaded = AtomicLong(0L)

            val ranges = (0 until threads).map { i ->
                val start = i * chunkSize
                val end = if (i == threads - 1) totalLength - 1 else (start + chunkSize - 1)
                val partFile = File(partDir, "part_$i.part")
                if (partFile.exists()) totalDownloaded.addAndGet(partFile.length())
                Triple(i, start..end, partFile)
            }

            coroutineScope {
                ranges.map { (_, range, partFile) ->
                    async(Dispatchers.IO) {
                        downloadChunk(urlString, range.first, range.last, partFile, headers) { bytes ->
                            onProgress(totalDownloaded.addAndGet(bytes), totalLength, threads)
                        }
                    }
                }.awaitAll()
            }

            if (isCancelled.get() || isPaused.get()) {
                return@withContext Result.failure(IllegalStateException(if (isPaused.get()) "PAUSED" else "CANCELLED"))
            }

            outputFile.outputStream().buffered().use { out ->
                ranges.sortedBy { it.first }.forEach { (_, _, partFile) ->
                    partFile.inputStream().buffered().use { input -> input.copyTo(out) }
                }
            }
            partDir.deleteRecursively()
            Result.success(outputFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun downloadChunk(
        urlString: String, start: Long, end: Long, partFile: File,
        headers: Map<String, String>, onBytesRead: (Long) -> Unit
    ) {
        val existing = if (partFile.exists()) partFile.length() else 0L
        val resumeStart = start + existing
        if (resumeStart > end) return
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Range", "bytes=$resumeStart-$end")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            conn.connect()
            RandomAccessFile(partFile, "rw").use { raf ->
                raf.seek(existing)
                conn.inputStream.use { input ->
                    val buffer = ByteArray(32 * 1024)
                    while (!isCancelled.get() && !isPaused.get()) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        raf.write(buffer, 0, read)
                        onBytesRead(read.toLong())
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadSingleStream(
        urlString: String, outputFile: File, totalLength: Long,
        headers: Map<String, String>, onProgress: (Long, Long, Int) -> Unit
    ) {
        val existing = if (outputFile.exists()) outputFile.length() else 0L
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            conn.connect()
            val isAppend = existing > 0 && conn.responseCode == HttpURLConnection.HTTP_PARTIAL
            var downloaded = if (isAppend) existing else 0L
            RandomAccessFile(outputFile, "rw").use { raf ->
                if (isAppend) raf.seek(existing) else raf.setLength(0)
                conn.inputStream.use { input ->
                    val buffer = ByteArray(32 * 1024)
                    while (!isCancelled.get() && !isPaused.get()) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        raf.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, totalLength, 1)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }
}
