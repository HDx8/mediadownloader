package com.taptech.mediasaver

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BgDark = Color(0xFF0F172A)
private val SurfaceDark = Color(0xFF1E293B)
private val CardBorder = Color(0xFF334155)
private val AccentTeal = Color(0xFF00C2A8)
private val AccentCyan = Color(0xFF4DD0E1)
private val TextPrimary = Color(0xFFF1F5F9)
private val TextMuted = Color(0xFF94A3B8)

class MainActivity : ComponentActivity() {
    private val viewModel: DownloaderViewModel by viewModels()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.init(this)
        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(intent)

        setContent {
            val lang by AppPrefs.language.collectAsState()
            val strings = remember(lang) { stringsFor(lang) }

            CompositionLocalProvider(LocalLayoutDirection provides lang.layoutDirection) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        primary = AccentTeal,
                        onPrimary = Color(0xFF00211B),
                        secondary = AccentCyan,
                        background = BgDark,
                        surface = SurfaceDark,
                        onBackground = TextPrimary,
                        onSurface = TextPrimary,
                        surfaceVariant = Color(0xFF263348),
                        onSurfaceVariant = TextMuted
                    )
                ) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = BgDark
                    ) {
                        MediaSaverMainScaffold(viewModel, lang, strings)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                val urlRegex = Regex("https?://\\S+")
                val foundUrl = urlRegex.find(sharedText)?.value ?: sharedText.trim()
                viewModel.updateUrl(foundUrl, fetchImmediately = true)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaSaverMainScaffold(
    viewModel: DownloaderViewModel,
    currentLang: AppLanguage,
    s: AppStrings
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }

    val state by viewModel.uiState.collectAsState()
    val history by viewModel.history.collectAsState()
    val engineReady by MediaSaverApp.engineReady.collectAsState()
    val isAutoUpdating by MediaSaverApp.isAutoUpdating.collectAsState()
    val initError by MediaSaverApp.initError.collectAsState()

    val statusDotColor = when {
        initError != null -> Color(0xFFEF4444)
        !engineReady || isAutoUpdating || state.isUpdatingEngine -> Color(0xFFF59E0B)
        else -> AccentTeal
    }
    val statusText = when {
        initError != null -> s.statusError
        state.isUpdatingEngine || isAutoUpdating -> s.statusUpdating
        !engineReady -> s.statusInit
        else -> s.statusReady
    }

    Scaffold(
        containerColor = BgDark,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = s.appTitle,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = TextPrimary
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(statusDotColor)
                            )
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                        }
                    }
                },
                actions = {
                    if (selectedTab == 1 && history.isNotEmpty()) {
                        IconButton(onClick = { viewModel.clearHistory() }) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = s.clearHistoryDesc)
                        }
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = s.settingsTitle)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgDark)
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = SurfaceDark,
                tonalElevation = 0.dp
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Download, contentDescription = null) },
                    label = { Text(s.tabDownload, fontWeight = FontWeight.Medium) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = AccentTeal,
                        selectedTextColor = AccentTeal,
                        indicatorColor = AccentTeal.copy(alpha = 0.16f),
                        unselectedIconColor = TextMuted,
                        unselectedTextColor = TextMuted
                    )
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (history.isNotEmpty()) {
                                    Badge(
                                        containerColor = Color(0xFFEF6C57),
                                        contentColor = Color.White
                                    ) {
                                        Text(history.size.toString())
                                    }
                                }
                            }
                        ) {
                            Icon(Icons.Default.History, contentDescription = null)
                        }
                    },
                    label = { Text(s.tabHistory, fontWeight = FontWeight.Medium) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = AccentTeal,
                        selectedTextColor = AccentTeal,
                        indicatorColor = AccentTeal.copy(alpha = 0.16f),
                        unselectedIconColor = TextMuted,
                        unselectedTextColor = TextMuted
                    )
                )
            }
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            if (selectedTab == 0) {
                DownloaderTab(viewModel, s)
            } else {
                HistoryTab(
                    history = history,
                    s = s,
                    onDelete = { viewModel.removeHistoryItem(it) }
                )
            }
        }
    }

    if (showSettings) {
        SettingsDialog(
            currentLang = currentLang,
            s = s,
            isUpdating = state.isUpdatingEngine || isAutoUpdating,
            onDismiss = { showSettings = false },
            onSelectLanguage = { AppPrefs.setLanguage(it) },
            onToggleAutoUpdate = { AppPrefs.setAutoUpdateEnabled(it) },
            onUpdateNow = {
                viewModel.updateEngineNow()
                showSettings = false
            }
        )
    }
}

@Composable
fun DownloaderTab(viewModel: DownloaderViewModel, s: AppStrings) {
    val state by viewModel.uiState.collectAsState()
    val dlState by viewModel.downloadState.collectAsState()
    val clipboardManager = LocalClipboardManager.current
    var showRawError by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // URL Input Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(SurfaceDark)
                .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
                .padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        val pasted = clipboardManager.getText()?.text
                        if (!pasted.isNullOrBlank()) {
                            viewModel.updateUrl(pasted.trim(), fetchImmediately = true)
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(
                        Icons.Default.ContentPaste,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(s.pasteBtn, fontWeight = FontWeight.Bold)
                }

                OutlinedTextField(
                    value = state.url,
                    onValueChange = { viewModel.updateUrl(it, fetchImmediately = false) },
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            s.urlHint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 13.sp,
                            color = TextMuted
                        )
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent
                    ),
                    trailingIcon = {
                        if (state.url.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateUrl("") }) {
                                Icon(Icons.Default.Clear, contentDescription = null, tint = TextMuted)
                            }
                        }
                    }
                )
            }
        }

        if (state.isFetchingInfo) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = AccentTeal
                )
                Text(s.fetchingInfo, style = MaterialTheme.typography.bodySmall, color = AccentCyan)
            }
        }

        // Thumbnail Preview Card (16:9)
        state.mediaInfo?.let { info ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(SurfaceDark)
                    .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(BgDark)
                ) {
                    if (!info.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = info.thumbnailUrl,
                            contentDescription = info.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            Icons.Default.VideoFile,
                            contentDescription = null,
                            tint = AccentTeal.copy(alpha = 0.5f),
                            modifier = Modifier
                                .size(48.dp)
                                .align(Alignment.Center)
                        )
                    }

                    if (info.durationSeconds > 0) {
                        val min = info.durationSeconds / 60
                        val sec = info.durationSeconds % 60
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Black.copy(alpha = 0.72f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "%02d:%02d".format(min, sec),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Text(
                    text = info.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = TextPrimary
                )
                if (info.uploader.isNotBlank()) {
                    Text(
                        text = info.uploader,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted
                    )
                }
            }
        }

        // Format & Quality Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(SurfaceDark)
                .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Segmented Video / Audio Switch
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(BgDark.copy(alpha = 0.65f))
                    .padding(4.dp)
            ) {
                val isVideo = state.mode == DownloadMode.VIDEO
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (isVideo) AccentTeal else Color.Transparent)
                        .clickable { viewModel.setMode(DownloadMode.VIDEO) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = s.videoMp4,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = if (isVideo) Color(0xFF00211B) else TextMuted
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (!isVideo) AccentTeal else Color.Transparent)
                        .clickable { viewModel.setMode(DownloadMode.AUDIO) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = s.audioOnly,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = if (!isVideo) Color(0xFF00211B) else TextMuted
                    )
                }
            }

            if (state.mode == DownloadMode.VIDEO) {
                val options = state.mediaInfo?.qualities?.ifEmpty { null } ?: listOf(
                    QualityOption(null),
                    QualityOption(1080),
                    QualityOption(720),
                    QualityOption(480),
                    QualityOption(360)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    options.forEach { opt ->
                        val selected = state.selectedHeight == opt.height
                        val label = if (opt.height != null) "${opt.height}p" else s.bestQuality
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) AccentTeal else BgDark.copy(alpha = 0.7f))
                                    .border(
                                        1.dp,
                                        if (selected) AccentTeal else CardBorder,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable { viewModel.selectHeight(opt.height) }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = if (selected) Color(0xFF00211B) else TextPrimary
                                )
                            }
                            if (!opt.approxSizeText.isNullOrBlank()) {
                                Text(
                                    text = opt.approxSizeText,
                                    fontSize = 11.sp,
                                    color = TextMuted
                                )
                            }
                        }
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("mp3", "m4a").forEach { fmt ->
                        val selected = state.selectedAudioFormat == fmt
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) AccentTeal else BgDark.copy(alpha = 0.7f))
                                .border(
                                    1.dp,
                                    if (selected) AccentTeal else CardBorder,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { viewModel.selectAudioFormat(fmt) }
                                .padding(horizontal = 20.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = fmt.uppercase(),
                                fontWeight = FontWeight.Bold,
                                color = if (selected) Color(0xFF00211B) else TextPrimary
                            )
                        }
                    }
                }
            }
        }

        // Download / Progress Button
        if (dlState.isDownloading) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SurfaceDark)
                    .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${s.downloadingBg}: ${dlState.activeTitle}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LinearProgressIndicator(
                    progress = { (dlState.progress / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(6.dp)),
                    color = AccentTeal
                )
                Text(
                    text = "${dlState.progress.toInt()}% • ${dlState.statusText}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
                OutlinedButton(
                    onClick = { viewModel.cancelDownload() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(s.cancelBtn)
                }
            }
        } else {
            val activeLabel = if (state.mode == DownloadMode.AUDIO) {
                "${s.downloadAudio} (${state.selectedAudioFormat.uppercase()})"
            } else {
                val q = if (state.selectedHeight != null) "${state.selectedHeight}p" else s.bestQuality
                "${s.downloadVideo} ($q)"
            }
            Button(
                onClick = { viewModel.startBackgroundDownload() },
                enabled = state.url.isNotBlank() && !state.isFetchingInfo,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Download, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(activeLabel, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        }

        // Clean Error Card with collapsible technical details
        val errSummary = state.errorSummary ?: dlState.errorSummary
        val errRaw = state.errorRaw ?: dlState.errorRaw
        if (errSummary != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF451A1A))
                    .border(1.dp, Color(0xFF991B1B), RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(errSummary, color = Color(0xFFFECACA), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                if (!errRaw.isNullOrBlank()) {
                    Text(
                        text = if (showRawError) s.hideDetails else s.showDetails,
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { showRawError = !showRawError }
                    )
                    AnimatedVisibility(visible = showRawError) {
                        Text(
                            text = errRaw,
                            color = Color(0xFFFEE2E2).copy(alpha = 0.85f),
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        val successMsg = state.successMessage ?: dlState.successMessage
        if (successMsg != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(AccentTeal.copy(alpha = 0.16f))
                    .border(1.dp, AccentTeal.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .padding(12.dp)
            ) {
                Text(successMsg, color = AccentTeal, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun HistoryTab(
    history: List<DownloadRecord>,
    s: AppStrings,
    onDelete: (String) -> Unit
) {
    val context = LocalContext.current
    val dateFormat = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()) }

    if (history.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Default.History,
                    contentDescription = null,
                    modifier = Modifier.size(52.dp),
                    tint = AccentTeal.copy(alpha = 0.5f)
                )
                Spacer(Modifier.height(10.dp))
                Text(s.emptyHistory, color = TextMuted)
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(history, key = { it.id }) { item ->
            val badgeBg = if (item.isAudio) Color(0xFF3B2F63) else Color(0xFF0D3D38)
            val badgeFg = if (item.isAudio) Color(0xFFC4B5FD) else AccentTeal

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SurfaceDark)
                    .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(badgeBg)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = if (item.isAudio) s.badgeAudio else s.badgeVideo,
                            color = badgeFg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = item.modeLabel,
                        fontSize = 12.sp,
                        color = AccentCyan
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = dateFormat.format(Date(item.timestampMs)),
                        fontSize = 11.sp,
                        color = TextMuted
                    )
                }

                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = TextPrimary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { openFile(context, item.filePath, isShare = false) }) {
                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(s.openBtn)
                    }
                    TextButton(onClick = { openFile(context, item.filePath, isShare = true) }) {
                        Icon(Icons.Default.Share, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(s.shareBtn)
                    }
                    IconButton(onClick = { onDelete(item.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = TextMuted)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDialog(
    currentLang: AppLanguage,
    s: AppStrings,
    isUpdating: Boolean,
    onDismiss: () -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onToggleAutoUpdate: (Boolean) -> Unit,
    onUpdateNow: () -> Unit
) {
    val autoUpdate by AppPrefs.autoUpdateEnabled.collectAsState()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceDark,
        title = {
            Text(s.settingsTitle, fontWeight = FontWeight.Bold, color = TextPrimary)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // Auto-update switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(s.autoUpdateLabel, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(s.autoUpdateSub, fontSize = 12.sp, color = TextMuted)
                    }
                    Switch(
                        checked = autoUpdate,
                        onCheckedChange = onToggleAutoUpdate
                    )
                }

                // Manual update button
                OutlinedButton(
                    onClick = onUpdateNow,
                    enabled = !isUpdating,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (isUpdating) s.statusUpdating else s.updateNowBtn)
                }

                // Language selector (6 languages)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.languageLabel, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            val selected = lang == currentLang
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectLanguage(lang) },
                                label = { Text(lang.nativeName) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(s.closeBtn, fontWeight = FontWeight.Bold)
            }
        }
    )
}

private fun openFile(context: android.content.Context, path: String, isShare: Boolean) {
    val file = File(path)
    if (!file.exists() || !file.isFile) {
        Toast.makeText(context, "File not found", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val ext = file.extension.lowercase(Locale.ROOT)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        val intent = if (isShare) {
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        context.startActivity(Intent.createChooser(intent, if (isShare) "Share" else "Open"))
    } catch (e: Exception) {
        Toast.makeText(context, e.localizedMessage ?: "Error", Toast.LENGTH_SHORT).show()
    }
}
