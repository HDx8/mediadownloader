package com.taptech.mediasaver

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Message
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream

data class SniffedMedia(
    val url: String,
    val title: String,
    val badge: String,
    val isDirect: Boolean
)

// Expanded Brave-style ad, popup, popunder & tracker filter list
private val AD_HOST_KEYWORDS = listOf(
    "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google",
    "pagead2.googlesyndication.com", "analytics.google.com", "googletagmanager.com",
    "ads.pubmatic.com", "adnxs.com", "taboola.com", "outbrain.com", "popads.net",
    "popcash.net", "propellerads.com", "exoclick.com", "mgid.com", "adsterra.com",
    "criteo.com", "scorecardresearch.com", "amazon-adsystem.com", "fbevents.js",
    "unityads.unity3d.com", "juicyads.com", "trafficjunky.com", "trafficstars.com",
    "clickadu.com", "hilltopads.com", "monetag.com", "admaven.com", "onclkds.com",
    "revcontent.com", "zergnet.com", "bidswitch.net", "rubiconproject.com",
    "openx.net", "casalemedia.com", "smartadserver.com", "advertising.com",
    "moatads.com", "quantserve.com", "zedo.com", "adform.net", "adroll.com",
    "media.net", "pushwoosh.com", "onesignal.com", "hotjar.com", "mixpanel.com",
    "ad-delivery.net", "profitablegatecpm.com", "highrevenuegate.com", "topcreativeformat.com"
)

private val COSMETIC_AD_BLOCK_JS = """
(function() {
  try {
    var styleId = 'thunder-shield-css';
    if (!document.getElementById(styleId)) {
      var st = document.createElement('style');
      st.id = styleId;
      st.innerHTML = [
        '.adsbygoogle',
        '[id^="div-gpt-ad"]',
        '[id^="google_ads_"]',
        '[class*="ad-banner"]',
        '[class*="ad_banner"]',
        '[class*="popup-overlay"]',
        '[class*="pop-overlay"]',
        '[class*="interstitial"]',
        'iframe[src*="doubleclick"]',
        'iframe[src*="googlesyndication"]',
        'iframe[src*="popads"]',
        'iframe[src*="adsterra"]',
        'iframe[src*="exoclick"]'
      ].join(',') + ' { display:none !important; visibility:hidden !important; height:0 !important; width:0 !important; pointer-events:none !important; }';
      document.head.appendChild(st);
    }
    window.open = function() { return null; };
  } catch (e) {}
})();
""".trimIndent()

private val SNIFF_EXTENSIONS = listOf(
    ".mp4", ".m3u8", ".webm", ".mkv", ".mov", ".avi",
    ".mp3", ".m4a", ".aac", ".ogg", ".wav", ".flac",
    ".pdf", ".zip", ".rar", ".7z", ".apk", ".doc", ".docx", ".xls", ".xlsx"
)

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

private fun isAdUrl(url: String): Boolean {
    val lower = url.lowercase()
    return AD_HOST_KEYWORDS.any { lower.contains(it) }
}

private fun isBlockedPopupScheme(url: String): Boolean {
    val lower = url.lowercase()
    return lower.startsWith("intent://") ||
        lower.startsWith("market://") ||
        lower.startsWith("itms-apps://") ||
        lower.startsWith("tg://resolve") && isAdUrl(lower)
}

private fun detectSniffedMedia(rawUrl: String): SniffedMedia? {
    val lower = rawUrl.lowercase()
    if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
    if (isAdUrl(lower)) return null

    val pathPart = lower.substringBefore("?").substringBefore("#")
    val matchedExt = SNIFF_EXTENSIONS.firstOrNull { pathPart.endsWith(it) }
        ?: if (lower.contains(".m3u8") || lower.contains("mime=video")) ".mp4" else null
    if (matchedExt == null) return null

    val badge = matchedExt.removePrefix(".").uppercase()
    val name = try {
        Uri.parse(rawUrl).lastPathSegment?.takeIf { it.isNotBlank() } ?: "media$matchedExt"
    } catch (_: Exception) {
        "media$matchedExt"
    }
    val isDirect = !pathPart.endsWith(".m3u8")
    return SniffedMedia(url = rawUrl, title = name, badge = badge, isDirect = isDirect)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserTab(
    isAr: Boolean,
    cancelLabel: String,
    onSendToDownloader: (url: String, title: String, isDirect: Boolean) -> Unit,
    onPlayMedia: (url: String, title: String) -> Unit
) {
    val adBlockEnabled by AppPrefs.adBlockEnabled.collectAsState()
    var desktopMode by remember { mutableStateOf(false) }
    var addressText by remember { mutableStateOf("https://www.google.com") }
    var currentUrl by remember { mutableStateOf("https://www.google.com") }
    var loadProgress by remember { mutableIntStateOf(0) }
    var blockedCount by remember { mutableIntStateOf(0) }
    var showDetectedDialog by remember { mutableStateOf(false) }

    val detectedList = remember { mutableStateListOf<SniffedMedia>() }
    val seenUrls = remember { mutableSetOf<String>() }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun navigateToInput() {
        val raw = addressText.trim()
        if (raw.isBlank()) return
        val target = when {
            raw.startsWith("http://", true) || raw.startsWith("https://", true) -> raw
            raw.contains(".") && !raw.contains(" ") -> "https://$raw"
            else -> "https://www.google.com/search?q=${Uri.encode(raw)}"
        }
        detectedList.clear()
        seenUrls.clear()
        blockedCount = 0
        currentUrl = target
        addressText = target
        webViewRef?.loadUrl(target)
    }

    fun applyDesktopMode(wv: WebView, enabled: Boolean) {
        wv.settings.apply {
            userAgentString = if (enabled) DESKTOP_USER_AGENT else WebSettings.getDefaultUserAgent(wv.context)
            useWideViewPort = enabled
            loadWithOverviewMode = enabled
            builtInZoomControls = true
            displayZoomControls = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(BgDark)) {
        // Address Bar Row
        Surface(color = SurfaceDark) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(onClick = { if (webViewRef?.canGoBack() == true) webViewRef?.goBack() }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                    }
                    IconButton(onClick = { if (webViewRef?.canGoForward() == true) webViewRef?.goForward() }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "Forward", tint = TextPrimary)
                    }
                    OutlinedTextField(
                        value = addressText,
                        onValueChange = { addressText = it },
                        singleLine = true,
                        placeholder = { Text(if (isAr) "ابحث أو أدخل رابطاً..." else "Search or enter URL...", fontSize = 13.sp) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { navigateToInput() }),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                    )
                    IconButton(onClick = { navigateToInput() }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Search, contentDescription = "Go", tint = AccentTeal)
                    }
                    IconButton(onClick = { webViewRef?.reload() }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reload", tint = TextPrimary)
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Quick Toggles: Brave-style Shield + Desktop Mode + Sniffer Badge + Grab Page
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = adBlockEnabled,
                            onClick = { AppPrefs.setAdBlockEnabled(!adBlockEnabled) },
                            label = {
                                val label = if (adBlockEnabled && blockedCount > 0) {
                                    if (isAr) "حماية ($blockedCount)" else "Shield ($blockedCount)"
                                } else {
                                    if (isAr) "حماية" else "Shield"
                                }
                                Text(label, fontSize = 11.sp)
                            },
                            leadingIcon = { Icon(Icons.Default.Shield, null, modifier = Modifier.size(14.dp)) }
                        )
                        FilterChip(
                            selected = desktopMode,
                            onClick = {
                                desktopMode = !desktopMode
                                webViewRef?.let {
                                    applyDesktopMode(it, desktopMode)
                                    it.reload()
                                }
                            },
                            label = { Text(if (isAr) "سطح المكتب" else "Desktop", fontSize = 11.sp) },
                            leadingIcon = { Icon(Icons.Default.Computer, null, modifier = Modifier.size(14.dp)) }
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { showDetectedDialog = true },
                            enabled = detectedList.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (detectedList.isNotEmpty()) AccentTeal else Color(0xFF334155)
                            ),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(Icons.Default.Download, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (isAr) "وسائط (${detectedList.size})" else "Media (${detectedList.size})",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(
                            onClick = { onSendToDownloader(currentUrl, "", false) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Default.OpenInNew,
                                contentDescription = if (isAr) "تحميل الصفحة" else "Download page",
                                tint = AccentCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        if (loadProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = AccentCyan,
                trackColor = SurfaceDark
            )
        }

        // Embedded WebView with Brave-style popup & ad blocking
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    // Strict popup blocking: route popups to onCreateWindow and drop them
                    settings.setSupportMultipleWindows(true)
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    applyDesktopMode(this, desktopMode)

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            loadProgress = newProgress
                        }

                        override fun onCreateWindow(
                            view: WebView?,
                            isDialog: Boolean,
                            isUserGesture: Boolean,
                            resultMsg: Message?
                        ): Boolean {
                            if (AppPrefs.adBlockEnabled.value) {
                                view?.post { blockedCount++ }
                                return false // Block popup / popunder completely
                            }
                            return super.onCreateWindow(view, isDialog, isUserGesture, resultMsg)
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (!url.isNullOrBlank()) {
                                currentUrl = url
                                addressText = url
                            }
                            if (AppPrefs.adBlockEnabled.value) {
                                view?.evaluateJavascript(COSMETIC_AD_BLOCK_JS, null)
                            }
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val reqUrl = request?.url?.toString() ?: return false
                            if (AppPrefs.adBlockEnabled.value && (isAdUrl(reqUrl) || isBlockedPopupScheme(reqUrl))) {
                                view?.post { blockedCount++ }
                                return true // Block redirect to ad / malicious popup
                            }
                            if (reqUrl.startsWith("thunder://", true)) {
                                return true
                            }
                            return false
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val reqUrl = request?.url?.toString() ?: return null
                            if (AppPrefs.adBlockEnabled.value && isAdUrl(reqUrl)) {
                                view?.post { blockedCount++ }
                                return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                            }
                            val found = detectSniffedMedia(reqUrl)
                            if (found != null && seenUrls.add(found.url)) {
                                view?.post { detectedList.add(0, found) }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }
                    }

                    setDownloadListener(DownloadListener { url, _, _, _, _ ->
                        if (!url.isNullOrBlank()) {
                            val name = UrlUtils.guessFileNameFromUrl(url)
                            val badge = UrlUtils.extractExtension(name).ifBlank { "FILE" }
                            if (seenUrls.add(url)) {
                                detectedList.add(0, SniffedMedia(url, name, badge, isDirect = true))
                            }
                            showDetectedDialog = true
                        }
                    })

                    loadUrl(currentUrl)
                    webViewRef = this
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth()
        )
    }

    if (showDetectedDialog) {
        AlertDialog(
            onDismissRequest = { showDetectedDialog = false },
            containerColor = SurfaceDark,
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isAr) "الوسائط والملفات المكتشفة" else "Detected Media & Files",
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        fontSize = 16.sp
                    )
                    TextButton(onClick = { detectedList.clear(); seenUrls.clear(); showDetectedDialog = false }) {
                        Text(if (isAr) "مسح" else "Clear", fontSize = 12.sp, color = Color(0xFFEF4444))
                    }
                }
            },
            text = {
                if (detectedList.isEmpty()) {
                    Text(
                        text = if (isAr) "لم يتم اكتشاف وسائط بعد. شغّل الفيديو في الصفحة أو أعد التحميل." else "No media detected yet. Play a video on the page or reload.",
                        color = TextMuted,
                        fontSize = 13.sp
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(detectedList, key = { it.url }) { item ->
                            Surface(
                                color = BgDark,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        color = AccentTeal.copy(alpha = 0.2f),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = item.badge,
                                            color = AccentTeal,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Text(
                                        text = item.title,
                                        color = TextPrimary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            showDetectedDialog = false
                                            onPlayMedia(item.url, item.title)
                                        },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(Icons.Default.PlayArrow, null, tint = AccentCyan)
                                    }
                                    IconButton(
                                        onClick = {
                                            showDetectedDialog = false
                                            onSendToDownloader(item.url, item.title, item.isDirect)
                                        },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(Icons.Default.Download, null, tint = AccentTeal)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDetectedDialog = false }) {
                    Text(cancelLabel)
                }
            }
        )
    }
}
