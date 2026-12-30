package com.taptech.mediasaver

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class RangeProbe(
    val supportsRange: Boolean,
    val totalBytes: Long
)

object SegmentedDownloader {
    private const val MIN_SEGMENT_SIZE_BYTES = 2L * 1024L * 1024L // 2 MB
    private const val BUFFER_SIZE = 64 * 1024

    fun probeRangeSupport(urlStr: String): RangeProbe {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12000
                readTimeout = 12000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0")
                setRequestProperty("Range", "bytes=0-0")
                connect()
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                val cr = conn.getHeaderField("Content-Range") ?: ""
                val total = cr.substringAfterLast("/", "").trim().toLongOrNull() ?: -1L
                RangeProbe(supportsRange = total > 0L, totalBytes = total)
            } else if (code in 200..299) {
                val acceptRanges = conn.getHeaderField("Accept-Ranges") ?: ""
                val len = conn.contentLengthLong
                val supports = acceptRanges.contains("bytes", ignoreCase = true) && len > 0L
                RangeProbe(supportsRange = supports, totalBytes = len)
            } else {
                RangeProbe(supportsRange = false, totalBytes = -1L)
            }
        } catch (_: Exception) {
            RangeProbe(supportsRange = false, totalBytes = -1L)
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    fun shouldUseSegmented(probe: RangeProbe, segments: Int): Boolean {
        return segments > 1 && probe.supportsRange && probe.totalBytes >= MIN_SEGMENT_SIZE_BYTES
    }

    fun downloadSegmented(
        urlStr: String,
        segDir: File,
        finalFile: File,
        totalBytes: Long,
        segments: Int,
        isStopped: () -> Boolean,
        isCancelled: () -> Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Double) -> Unit
    ): Long {
        if (!segDir.exists()) segDir.mkdirs()

        val segCount = segments.coerceIn(2, 8)
        val chunkSize = totalBytes / segCount
        val ranges = Array(segCount) { i ->
            val start = i * chunkSize
            val end = if (i == segCount - 1) totalBytes - 1L else (start + chunkSize - 1L)
            start to end
        }

        val totalDownloaded = AtomicLong(0L)
        for (i in 0 until segCount) {
            val f = File(segDir, "seg_$i.part")
            val expected = (ranges[i].second - ranges[i].first) + 1L
            if (f.exists()) {
                val len = f.length().coerceAtMost(expected)
                totalDownloaded.addAndGet(len)
            }
        }

        val activeConns = Collections.synchronizedList(mutableListOf<HttpURLConnection>())
        val firstError = AtomicReference<Throwable?>(null)
        val latch = CountDownLatch(segCount)
        val executor = Executors.newFixedThreadPool(segCount)

        for (i in 0 until segCount) {
            executor.execute {
                var conn: HttpURLConnection? = null
                try {
                    val (start, end) = ranges[i]
                    val expected = (end - start) + 1L
                    val segFile = File(segDir, "seg_$i.part")
                    var already = if (segFile.exists()) segFile.length() else 0L
                    if (already >= expected) {
                        return@execute
                    }
                    if (isStopped()) {
                        return@execute
                    }

                    val reqStart = start + already
                    conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15000
                        readTimeout = 30000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "Mozilla/5.0")
                        setRequestProperty("Range", "bytes=$reqStart-$end")
                        connect()
                    }
                    activeConns.add(conn)

                    val code = conn.responseCode
                    if (code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK) {
                        throw RuntimeException("HTTP $code on segment $i")
                    }
                    val appendMode = (code == HttpURLConnection.HTTP_PARTIAL && already > 0L)
                    if (!appendMode && already > 0L) {
                        totalDownloaded.addAndGet(-already)
                        already = 0L
                    }

                    conn.inputStream.use { input ->
                        FileOutputStream(segFile, appendMode).use { output ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            var remaining = expected - already
                            while (remaining > 0L) {
                                if (isStopped() || firstError.get() != null) {
                                    throw InterruptedException("Stopped")
                                }
                                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                                val read = input.read(buffer, 0, toRead)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                remaining -= read
                                totalDownloaded.addAndGet(read.toLong())
                            }
                        }
                    }
                } catch (e: Throwable) {
                    if (!isStopped()) {
                        firstError.compareAndSet(null, e)
                    }
                } finally {
                    conn?.let {
                        activeConns.remove(it)
                        try { it.disconnect() } catch (_: Exception) {}
                    }
                    latch.countDown()
                }
            }
        }

        // Smooth speed monitor loop while segments are running
        var windowStart = System.currentTimeMillis()
        var lastBytes = totalDownloaded.get()
        var smoothedSpeed = 0.0

        while (latch.count > 0L) {
            if (isStopped()) {
                synchronized(activeConns) {
                    for (c in activeConns) {
                        try { c.disconnect() } catch (_: Exception) {}
                    }
                }
                break
            }
            try { Thread.sleep(400L) } catch (_: InterruptedException) { break }

            val now = System.currentTimeMillis()
            val dt = now - windowStart
            if (dt >= 800L) {
                val cur = totalDownloaded.get()
                val delta = (cur - lastBytes).coerceAtLeast(0L)
                val instantSpeed = (delta * 1000.0) / dt
                smoothedSpeed = if (smoothedSpeed <= 0.0) instantSpeed else (0.55 * smoothedSpeed + 0.45 * instantSpeed)
                windowStart = now
                lastBytes = cur
                onProgress(cur, totalBytes, smoothedSpeed)
            }
        }

        latch.await()
        executor.shutdownNow()

        if (isStopped()) {
            if (isCancelled()) {
                segDir.deleteRecursively()
            }
            throw InterruptedException("Stopped")
        }

        val err = firstError.get()
        if (err != null) {
            throw err
        }

        // Merge segments in order into finalFile
        val buffer = ByteArray(BUFFER_SIZE)
        var mergedBytes = 0L
        FileOutputStream(finalFile, false).use { out ->
            for (i in 0 until segCount) {
                val segFile = File(segDir, "seg_$i.part")
                if (!segFile.exists()) throw RuntimeException("Missing segment $i")
                FileInputStream(segFile).use { inp ->
                    while (true) {
                        val read = inp.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        mergedBytes += read
                    }
                }
            }
        }

        segDir.deleteRecursively()
        return mergedBytes
    }
}
