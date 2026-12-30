package com.taptech.mediasaver

import android.annotation.SuppressLint
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

data class DetectedMedia(
    val url: String,
    val title: String = "فيديو",
    val resolution: String = "غير معروف",
    val duration: String = "--:--",
    val sizeText: String = "غير معروف"
)

object BraveStyleAdBlocker {
    private val blockedHosts = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adservice.google.com", "popads.net", "popcash.net", "propellerads.com",
        "adsterra.com", "exoclick.com", "juicyads.com", "mgid.com",
        "taboola.com", "outbrain.com", "trafficjunky.net", "clickadu.com",
        "hilltopads.net", "revcontent.com", "zedo.com", "adnxs.com"
    )

    fun isBlocked(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        return blockedHosts.any { lower.contains(it) } ||
                lower.contains("/ads/") ||
                lower.contains("popunder") ||
                lower.contains("popup.js")
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    initialUrl: String = "https://www.google.com",
    onDownloadSelected: (DetectedMedia) -> Unit,
    onClose: () -> Unit
) {
    var urlInput by remember { mutableStateOf(initialUrl) }
    var desktopMode by remember { mutableStateOf(false) }
    var adBlockEnabled by remember { mutableStateOf(true) }
    var showMediaSheet by remember { mutableStateOf(false) }
    val detectedList = remember { mutableStateListOf<DetectedMedia>() }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) wv.goBack() else onClose()
    }

    Column(modifier = Modifier.fillMaxSize().background(BgDark)) {
        Surface(color = SurfaceDark, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        val wv = webViewRef
                        if (wv != null && wv.canGoBack()) wv.goBack() else onClose()
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "رجوع", tint = TextPrimary)
                }

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(color = TextPrimary, fontSize = 12.sp),
                    modifier = Modifier.weight(1f).height(36.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = {
                        val target = if (urlInput.startsWith("http")) urlInput else "https://$urlInput"
                        webViewRef?.loadUrl(target)
                    })
                )

                IconButton(onClick = { adBlockEnabled = !adBlockEnabled }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Shield, contentDescription = "مانع الإعلانات", tint = if (adBlockEnabled) AccentTeal else TextMuted)
                }

                IconButton(
                    onClick = {
                        desktopMode = !desktopMode
                        webViewRef?.settings?.userAgentString = if (desktopMode) {
                            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                        } else {
                            WebSettings.getDefaultUserAgent(webViewRef!!.context)
                        }
                        webViewRef?.reload()
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(Icons.Default.DesktopWindows, contentDescription = "سطح المكتب", tint = if (desktopMode) AccentCyan else TextMuted)
                }

                BadgedBox(badge = { if (detectedList.isNotEmpty()) Badge(containerColor = AccentTeal) { Text("${detectedList.size}") } }) {
                    IconButton(onClick = { showMediaSheet = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Download, contentDescription = "الوسائط", tint = AccentCyan)
                    }
                }
            }
        }

        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.setSupportMultipleWindows(false)
                    settings.javaScriptCanOpenWindowsAutomatically = false

                    webChromeClient = object : WebChromeClient() {
                        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                            return if (adBlockEnabled) false else super.onCreateWindow(view, isDialog, isUserGesture, resultMsg)
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                            val reqUrl = request?.url?.toString() ?: return null
                            if (adBlockEnabled && BraveStyleAdBlocker.isBlocked(reqUrl)) {
                                return WebResourceResponse("text/plain", "UTF-8", null)
                            }
                            if (reqUrl.contains(".mp4", true) || reqUrl.contains(".m3u8", true) || reqUrl.contains(".webm", true)) {
                                if (detectedList.none { it.url == reqUrl }) {
                                    detectedList.add(DetectedMedia(reqUrl, view?.title ?: "فيديو", "تلقائي", "--:--", "جاهز للفحص"))
                                }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val reqUrl = request?.url?.toString() ?: return false
                            return adBlockEnabled && BraveStyleAdBlocker.isBlocked(reqUrl)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            urlInput = url ?: urlInput
                            view?.evaluateJavascript("(function(){var v=document.querySelectorAll('video');var r=[];for(var i=0;i<v.length;i++){var x=v[i];var s=x.currentSrc||x.src;if(s){var res=(x.videoWidth&&x.videoHeight)?(x.videoWidth+'x'+x.videoHeight):'غير معروف';var dur=isFinite(x.duration)?Math.floor(x.duration/60)+':'+('0'+Math.floor(x.duration%60)).slice(-2):'--:--';r.push(s+'||'+res+'||'+dur);}}return r.join(';;');})();") { raw ->
                                val cleaned = raw?.trim('"') ?: return@evaluateJavascript
                                if (cleaned.isNotBlank() && cleaned != "null") {
                                    cleaned.split(";;").forEach { entry ->
                                        val parts = entry.split("||")
                                        if (parts.isNotEmpty()) {
                                            val vUrl = parts[0]
                                            val res = parts.getOrNull(1) ?: "غير معروف"
                                            val dur = parts.getOrNull(2) ?: "--:--"
                                            val idx = detectedList.indexOfFirst { it.url == vUrl }
                                            val item = DetectedMedia(vUrl, view.title ?: "فيديو", res, dur, "جاهز للفحص")
                                            if (idx >= 0) detectedList[idx] = item else detectedList.add(item)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    loadUrl(initialUrl)
                    webViewRef = this
                }
            }
        )
    }

    if (showMediaSheet) {
        AlertDialog(
            onDismissRequest = { showMediaSheet = false },
            containerColor = SurfaceDark,
            title = { Text("الفيديوهات المكتشفة", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                if (detectedList.isEmpty()) {
                    Text("لم يتم التقاط أي فيديو بعد.", color = TextMuted)
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(detectedList) { media ->
                            Card(colors = CardDefaults.cardColors(containerColor = BgDark), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(media.title, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("الدقة: ${media.resolution} | المدة: ${media.duration} | الحجم: ${media.sizeText}", color = TextMuted, fontSize = 11.sp)
                                    }
                                    Button(onClick = { showMediaSheet = false; onDownloadSelected(media) }, colors = ButtonDefaults.buttonColors(containerColor = AccentTeal)) {
                                        Text("تحميل")
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMediaSheet = false }) { Text("إغلاق", color = AccentCyan) }
            }
        )
    }
}
