package com.taptech.mediasaver

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import java.io.File

data class PlayerRequest(
    val source: String, // file path, content:// uri, or http(s):// url
    val title: String
)

fun launchExternalPlayer(context: Context, source: String, title: String) {
    try {
        val uri: Uri = when {
            source.startsWith("http://", true) || source.startsWith("https://", true) || source.startsWith("content://", true) -> {
                Uri.parse(source)
            }
            else -> {
                val f = File(source)
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
            }
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, if (title.endsWith(".mp3", true) || title.endsWith(".m4a", true) || title.endsWith(".wav", true)) "audio/*" else "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, title))
    } catch (_: Exception) {
        Toast.makeText(context, "لا يوجد مشغل خارجي متاح / No external player found", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun InAppPlayerDialog(
    request: PlayerRequest,
    isAr: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var errorText by remember { mutableStateOf<String?>(null) }

    val playbackUri: Uri = remember(request.source) {
        when {
            request.source.startsWith("http://", true) ||
                request.source.startsWith("https://", true) ||
                request.source.startsWith("content://", true) -> Uri.parse(request.source)
            else -> Uri.fromFile(File(request.source))
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().background(Color.Black),
            color = Color.Black
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Player Top Bar
                Surface(color = SurfaceDark) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = TextPrimary)
                        }
                        Text(
                            text = request.title,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { launchExternalPlayer(context, request.source, request.title) }
                        ) {
                            Icon(Icons.Default.OpenInNew, null, modifier = Modifier.size(16.dp), tint = AccentCyan)
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (isAr) "مشغل خارجي" else "External",
                                color = AccentCyan,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                // Native VideoView + MediaController
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    val err = errorText
                    if (err != null) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(err, color = Color(0xFFFECACA), fontSize = 14.sp)
                            Button(
                                onClick = { launchExternalPlayer(context, request.source, request.title) },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.OpenInNew, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (isAr) "تشغيل في مشغل خارجي (VLC / MX)" else "Open in External Player")
                            }
                        }
                    } else {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    val controller = MediaController(ctx)
                                    controller.setAnchorView(this)
                                    setMediaController(controller)
                                    setVideoURI(playbackUri)
                                    setOnPreparedListener { mp ->
                                        mp.isLooping = false
                                        start()
                                    }
                                    setOnErrorListener { _, _, _ ->
                                        errorText = if (isAr) {
                                            "تعذّر تشغيل هذا التنسيق بالمشغل الداخلي. جرّب المشغل الخارجي."
                                        } else {
                                            "Unable to play this format internally. Try an external player."
                                        }
                                        true
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }
}
