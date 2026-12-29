package com.taptech.mediasaver

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import androidx.documentfile.provider.DocumentFile
import coil.compose.AsyncImage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BgDeep = Color(0xFF08101C)
private val GlassCard = Color(0x99162235)
private val GlassBorder = Color(0x33FFFFFF)
private val AccentCyan = Color(0xFF22D3EE)
private val AccentTeal = Color(0xFF00E5C4)
private val TextPrimary = Color(0xFFF8FAFC)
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
                        background = BgDeep,
                        surface = Color(0xFF131F31),
                        onBackground = TextPrimary,
                        onSurface = TextPrimary
                    )
                ) {
                    MediaSaverLivingCanvas(viewModel, lang, strings)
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

@Composable
fun MediaSaverLivingCanvas(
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

    Box(modifier = Modifier.fillMaxSize().background(BgDeep)) {
        // Living Canvas blurred thumbnail backdrop
        val thumbUrl = state.mediaInfo?.thumbnailUrl
        if (!thumbUrl.isNullOrBlank()) {
            AsyncImage(
                model = thumbUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(32.dp)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xCC070E18),
                                Color(0xBB091220),
                                Color(0xEE070C14)
                            )
                        )
                    )
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(Color(0xFF133044), BgDeep),
                            radius = 900f
                        )
                    )
            )
        }

        Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            // Minimal Top Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = s.appTitle,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 22.sp,
                        color = TextPrimary
                    )
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusDotColor)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (selectedTab == 1 && history.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.clearHistory() },
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(GlassCard)
                                .border(1.dp, GlassBorder, CircleShape)
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = s.clearHistoryDesc, tint = TextPrimary)
                        }
                    }
                    IconButton(
                        onClick = { showSettings = true },
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(GlassCard)
                            .border(1.dp, GlassBorder, CircleShape)
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = s.settingsTitle, tint = TextPrimary)
                    }
                }
            }

            // Active Content Area
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (selectedTab == 0) {
                    DownloaderTab(viewModel, s)
                } else {
                    HistoryTab(history = history, s = s, onDelete = { viewModel.removeHistoryItem(it) })
                }
            }

            // Floating Frosted Capsule Bottom Dock
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 42.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(32.dp))
                        .background(Color(0xCC121E2E))
                        .border(1.dp, GlassBorder, RoundedCornerShape(32.dp))
                        .padding(6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    DockTabItem(
                        label = s.tabDownload,
                        selected = selectedTab == 0,
                        badgeCount = 0,
                        icon = { Icon(Icons.Default.Download, null, modifier = Modifier.size(20.dp)) },
                        onClick = { selectedTab = 0 },
                        modifier = Modifier.weight(1f)
                    )
                    DockTabItem(
                        label = s.tabHistory,
                        selected = selectedTab == 1,
                        badgeCount = history.size,
                        icon = { Icon(Icons.Default.History, null, modifier = Modifier.size(20.dp)) },
                        onClick = { selectedTab = 1 },
                        modifier = Modifier.weight(1f)
                    )
                }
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
private fun DockTabItem(
    label: String,
    selected: Boolean,
    badgeCount: Int,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(26.dp))
            .background(if (selected) AccentTeal.copy(alpha = 0.2f) else Color.Transparent)
            .clickable { onClick() }
            .padding(vertical = 10.dp, horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected) AccentCyan else TextMuted) {
            Box {
                icon()
                if (badgeCount > 0) {
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .align(Alignment.TopEnd)
                            .offset(x = 6.dp, y = (-6).dp)
                            .clip(CircleShape)
                            .background(Color(0xFFEF6C57)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (badgeCount > 9) "9+" else badgeCount.toString(),
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            Text(label, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
        }
    }
}

@Composable
fun DownloaderTab(viewModel: DownloaderViewModel, s: AppStrings) {
    val state by viewModel.uiState.collectAsState()
    val tasks by viewModel.tasks.collectAsState()
    val clipboardManager = LocalClipboardManager.current
    var showRawError by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Glass URL Pill Input
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(GlassCard)
                .border(1.dp, GlassBorder, RoundedCornerShape(28.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Button(
                onClick = {
                    val pasted = clipboardManager.getText()?.text
                    if (!pasted.isNullOrBlank()) {
                        viewModel.updateUrl(pasted.trim(), fetchImmediately = true)
                    }
                },
                shape = RoundedCornerShape(22.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentTeal, contentColor = Color(0xFF00211B)),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Icon(Icons.Default.ContentPaste, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(s.pasteBtn, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }

            OutlinedTextField(
                value = state.url,
                onValueChange = { viewModel.updateUrl(it, fetchImmediately = false) },
                modifier = Modifier.weight(1f),
                placeholder = { Text(s.urlHint, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = TextMuted) },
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
                            Icon(Icons.Default.Clear, null, tint = TextMuted)
                        }
                    }
                }
            )
        }

        if (state.isFetchingInfo) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 6.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = AccentCyan)
                Text(s.fetchingInfo, fontSize = 12.sp, color = AccentCyan)
            }
        }

        // Direct File Preview Card with Colored Type Badge & Pre-download Size
        if (state.isDirectFile) {
            val extBadge = state.directFileTypeBadge.ifBlank { "FILE" }
            val badgeColor = when (extBadge) {
                "PDF" -> Color(0xFFEF4444)
                "ZIP", "RAR", "7Z", "TAR", "GZ" -> Color(0xFFF59E0B)
                "APK", "XAPK" -> Color(0xFF10B981)
                "DOC", "DOCX", "TXT", "EPUB" -> Color(0xFF3B82F6)
                "XLS", "XLSX", "CSV" -> Color(0xFF22C55E)
                "JPG", "JPEG", "PNG", "WEBP", "GIF", "SVG" -> Color(0xFFA855F7)
                else -> AccentCyan
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(GlassCard)
                    .border(1.dp, badgeColor.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 58.dp, height = 54.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(badgeColor.copy(alpha = 0.2f))
                        .border(1.dp, badgeColor.copy(alpha = 0.7f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = extBadge,
                        color = badgeColor,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(s.directFileDetected, fontSize = 11.sp, color = AccentCyan, fontWeight = FontWeight.Bold)
                        if (!state.directFileSizeText.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0x44FFFFFF))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(state.directFileSizeText!!, fontSize = 10.sp, color = TextPrimary, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Text(
                        text = state.directFileName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Video Thumbnail Preview Card (16:9)
        state.mediaInfo?.let { info ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(GlassCard)
                    .border(
                        width = if (tasks.any { it.status == TaskStatus.DOWNLOADING }) 2.dp else 1.dp,
                        color = if (tasks.any { it.status == TaskStatus.DOWNLOADING }) AccentCyan.copy(alpha = 0.75f) else GlassBorder,
                        shape = RoundedCornerShape(22.dp)
                    )
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(BgDeep)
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
                            Icons.Default.VideoFile, null,
                            tint = AccentTeal.copy(alpha = 0.5f),
                            modifier = Modifier.size(48.dp).align(Alignment.Center)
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
                                .background(Color.Black.copy(alpha = 0.7f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text("%02d:%02d".format(min, sec), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Text(
                    text = info.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = TextPrimary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                if (info.uploader.isNotBlank()) {
                    Text(
                        text = info.uploader,
                        fontSize = 12.sp,
                        color = TextMuted,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }
        }

        // Format & Quality Selector (hidden for direct non-media files)
        if (!state.isDirectFile) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(GlassCard)
                    .border(1.dp, GlassBorder, RoundedCornerShape(22.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0x66060C16))
                        .padding(4.dp)
                ) {
                    val isVideo = state.mode == DownloadMode.VIDEO
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (isVideo) AccentTeal else Color.Transparent)
                            .clickable { viewModel.setMode(DownloadMode.VIDEO) }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(s.videoMp4, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = if (isVideo) Color(0xFF00211B) else TextMuted)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (!isVideo) AccentTeal else Color.Transparent)
                            .clickable { viewModel.setMode(DownloadMode.AUDIO) }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(s.audioOnly, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = if (!isVideo) Color(0xFF00211B) else TextMuted)
                    }
                }

                if (state.mode == DownloadMode.VIDEO) {
                    val options = state.mediaInfo?.qualities?.ifEmpty { null } ?: listOf(
                        QualityOption(null), QualityOption(1080), QualityOption(720), QualityOption(480), QualityOption(360)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        options.forEach { opt ->
                            val selected = state.selectedHeight == opt.height
                            val label = if (opt.height != null) "${opt.height}p" else s.bestQuality
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (selected) AccentTeal else Color(0x66060C16))
                                        .border(1.dp, if (selected) AccentTeal else GlassBorder, RoundedCornerShape(12.dp))
                                        .clickable { viewModel.selectHeight(opt.height) }
                                        .padding(horizontal = 14.dp, vertical = 9.dp)
                                ) {
                                    Text(label, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = if (selected) Color(0xFF00211B) else TextPrimary)
                                }
                                if (!opt.approxSizeText.isNullOrBlank()) {
                                    Text(opt.approxSizeText, fontSize = 10.sp, color = TextMuted)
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
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) AccentTeal else Color(0x66060C16))
                                    .border(1.dp, if (selected) AccentTeal else GlassBorder, RoundedCornerShape(12.dp))
                                    .clickable { viewModel.selectAudioFormat(fmt) }
                                    .padding(horizontal = 20.dp, vertical = 9.dp)
                            ) {
                                Text(fmt.uppercase(), fontWeight = FontWeight.Bold, color = if (selected) Color(0xFF00211B) else TextPrimary)
                            }
                        }
                    }
                }
            }
        }

        // Always-available Download / Add-to-Queue Button
        val activeLabel = when {
            state.isDirectFile -> s.downloadFile
            state.mode == DownloadMode.AUDIO -> "${s.downloadAudio} (${state.selectedAudioFormat.uppercase()})"
            else -> {
                val q = if (state.selectedHeight != null) "${state.selectedHeight}p" else s.bestQuality
                "${s.downloadVideo} ($q)"
            }
        }
        Button(
            onClick = { viewModel.startBackgroundDownload() },
            enabled = state.url.isNotBlank() && !state.isFetchingInfo,
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AccentTeal, contentColor = Color(0xFF00211B)),
            modifier = Modifier.fillMaxWidth().height(54.dp)
        ) {
            Icon(Icons.Default.Download, null)
            Spacer(Modifier.width(8.dp))
            Text(activeLabel, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
        }

        // Multi-download Queue Cards (up to 2 concurrent + waiting queue)
        tasks.forEach { task ->
            val isRunning = task.status == TaskStatus.DOWNLOADING
            val isQueued = task.status == TaskStatus.QUEUED
            val isDone = task.status == TaskStatus.COMPLETED
            val isFail = task.status == TaskStatus.FAILED
            val accent = when (task.status) {
                TaskStatus.DOWNLOADING -> AccentCyan
                TaskStatus.COMPLETED -> AccentTeal
                TaskStatus.FAILED -> Color(0xFFEF4444)
                TaskStatus.QUEUED -> Color(0xFFF59E0B)
                TaskStatus.CANCELLED -> TextMuted
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(GlassCard)
                    .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = task.title,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    if (isRunning) {
                        Text("${task.progress.toInt()}%", fontWeight = FontWeight.ExtraBold, color = AccentCyan, fontSize = 14.sp)
                    } else if (isQueued) {
                        Text("...", fontWeight = FontWeight.Bold, color = accent, fontSize = 14.sp)
                    } else if (isDone) {
                        Text("✓", fontWeight = FontWeight.ExtraBold, color = AccentTeal, fontSize = 16.sp)
                    }
                    IconButton(
                        onClick = {
                            if (isRunning || isQueued) viewModel.cancelTask(task.id) else viewModel.dismissTask(task.id)
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Default.Clear, null, tint = TextMuted, modifier = Modifier.size(16.dp))
                    }
                }

                if (isRunning || isQueued) {
                    LinearProgressIndicator(
                        progress = { (task.progress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(6.dp)),
                        color = accent,
                        trackColor = Color(0x44FFFFFF)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${s.speedLabel}: ${task.speedText}", fontSize = 12.sp, color = TextPrimary, fontWeight = FontWeight.Medium)
                        Text("${s.sizeLabel}: ${task.sizeText}", fontSize = 12.sp, color = TextPrimary, fontWeight = FontWeight.Medium)
                    }
                } else if (isDone) {
                    Text("${s.savedPrefix} ${AppPrefs.saveLocationLabel.value}", fontSize = 12.sp, color = AccentTeal)
                } else if (isFail && task.errorSummary != null) {
                    Text(task.errorSummary, fontSize = 12.sp, color = Color(0xFFFECACA))
                }
            }
        }

        // Clean Error Card with collapsible details
        val errSummary = state.errorSummary
        val errRaw = state.errorRaw
        if (errSummary != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xBB3B1219))
                    .border(1.dp, Color(0xFFEF4444).copy(alpha = 0.6f), RoundedCornerShape(16.dp))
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
                        Text(errRaw, color = Color(0xFFFEE2E2).copy(alpha = 0.85f), fontSize = 11.sp)
                    }
                }
            }
        }

        val successMsg = state.successMessage
        if (successMsg != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(AccentTeal.copy(alpha = 0.18f))
                    .border(1.dp, AccentTeal.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    .padding(12.dp)
            ) {
                Text(successMsg, color = AccentTeal, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }

        Spacer(Modifier.height(6.dp))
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
                Icon(Icons.Default.History, null, modifier = Modifier.size(52.dp), tint = AccentCyan.copy(alpha = 0.5f))
                Spacer(Modifier.height(10.dp))
                Text(s.emptyHistory, color = TextMuted)
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(history, key = { it.id }) { item ->
            val (badgeBg, badgeFg, badgeText) = when (item.itemType) {
                MediaItemType.AUDIO -> Triple(Color(0xFF3B2F63), Color(0xFFC4B5FD), s.badgeAudio)
                MediaItemType.FILE -> Triple(Color(0xFF1E3A5F), Color(0xFF93C5FD), s.badgeFile)
                MediaItemType.VIDEO -> Triple(Color(0xFF0D3D38), AccentTeal, s.badgeVideo)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(GlassCard)
                    .border(1.dp, GlassBorder, RoundedCornerShape(18.dp))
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
                        Text(badgeText, color = badgeFg, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(item.modeLabel, fontSize = 12.sp, color = AccentCyan)
                    Spacer(Modifier.weight(1f))
                    Text(dateFormat.format(Date(item.timestampMs)), fontSize = 11.sp, color = TextMuted)
                }

                Text(item.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, color = TextPrimary)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { openStoredFile(context, item.filePath, isShare = false) }) {
                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(s.openBtn)
                    }
                    TextButton(onClick = { openStoredFile(context, item.filePath, isShare = true) }) {
                        Icon(Icons.Default.Share, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(s.shareBtn)
                    }
                    IconButton(onClick = { onDelete(item.id) }) {
                        Icon(Icons.Default.Delete, null, tint = TextMuted)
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
    val context = LocalContext.current
    val autoUpdate by AppPrefs.autoUpdateEnabled.collectAsState()
    val saveLabel by AppPrefs.saveLocationLabel.collectAsState()
    val activePreset by AppPrefs.savePreset.collectAsState()
    val customUri by AppPrefs.customTreeUri.collectAsState()

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (_: Exception) { }
            val name = DocumentFile.fromTreeUri(context, uri)?.name ?: uri.lastPathSegment ?: "Custom"
            AppPrefs.setCustomFolder(uri.toString(), name)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF131F31),
        title = { Text(s.settingsTitle, fontWeight = FontWeight.Bold, color = TextPrimary) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Save Folder section
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.FolderOpen, null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                        Text("${s.saveFolderLabel}: ", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(saveLabel, fontSize = 12.sp, color = AccentTeal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AppPrefs.PRESET_FOLDERS.forEach { preset ->
                            FilterChip(
                                selected = customUri == null && activePreset == preset,
                                onClick = { AppPrefs.selectPresetFolder(preset) },
                                label = { Text(preset, fontSize = 11.sp) }
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { folderPicker.launch(null) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(s.changeFolderBtn, fontSize = 12.sp)
                    }
                }
                // Language picker
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.languageLabel, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = lang == currentLang,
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
                Text(s.closeBtn, fontWeight = FontWeight.Bold, color = AccentCyan)
            }
        }
    )
}

private fun openStoredFile(context: android.content.Context, pathOrUri: String, isShare: Boolean) {
    try {
        val uri: Uri
        val mime: String
        if (pathOrUri.startsWith("content://")) {
            uri = Uri.parse(pathOrUri)
            mime = context.contentResolver.getType(uri) ?: "*/*"
        } else {
            val file = File(pathOrUri)
            if (!file.exists() || !file.isFile) {
                Toast.makeText(context, "File not found", Toast.LENGTH_SHORT).show()
                return
            }
            uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val ext = file.extension.lowercase(Locale.ROOT)
            mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        }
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
