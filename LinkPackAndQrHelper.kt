package com.taptech.mediasaver

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

object LinkPackAndQrHelper {

    fun createCompactPackLink(urls: List<String>): String {
        val raw = urls.joinToString("\n").toByteArray(Charsets.UTF_8)
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(raw)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val count = deflater.deflate(buf)
            out.write(buf, 0, count)
        }
        deflater.end()
        val encoded = Base64.encodeToString(out.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return "thunder://pack?d=$encoded"
    }

    fun decodeCompactPackLink(deepLink: String): List<String> {
        if (!deepLink.startsWith("thunder://pack?d=")) return listOf(deepLink)
        val encoded = deepLink.removePrefix("thunder://pack?d=")
        val compressed = Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val inflater = Inflater()
        inflater.setInput(compressed)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!inflater.finished()) {
            val count = inflater.inflate(buf)
            if (count == 0 && inflater.needsInput()) break
            out.write(buf, 0, count)
        }
        inflater.end()
        return out.toString(Charsets.UTF_8.name()).lines().filter { it.isNotBlank() }
    }

    fun saveQrToGallery(context: Context, bitmap: Bitmap, fileName: String = "Thunder_QR_${System.currentTimeMillis()}.png"): Boolean {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Thunder")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            context.contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun sharePack(context: Context, compactLink: String, qrBitmap: Bitmap?, shareLink: Boolean, shareQr: Boolean) {
        val intent = Intent(Intent.ACTION_SEND)
        if (shareQr && qrBitmap != null) {
            val cacheFile = File(context.cacheDir, "thunder_share_qr.png")
            FileOutputStream(cacheFile).use { qrBitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", cacheFile)
            intent.type = "image/png"
            intent.putExtra(Intent.EXTRA_STREAM, uri)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (shareLink) intent.putExtra(Intent.EXTRA_TEXT, compactLink)
        } else {
            intent.type = "text/plain"
            intent.putExtra(Intent.EXTRA_TEXT, compactLink)
        }
        context.startActivity(Intent.createChooser(intent, "مشاركة الحزمة"))
    }
}
