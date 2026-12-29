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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.documentfile.provider.DocumentFile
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
                    Surface(modifier = Modifier.fillMaxSize(), color = BgDark) {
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
                this, Manifest.permission.POST_NOTIFICATIONS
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
        !engineReady || isAutoUpdating -> Color(0xFFF59E0B)
        else -> AccentTeal
    }
    val statusText = when {
        initError != null -> s.statusError
        isAutoUpdating -> s.statusUpdating
        !engineReady -> s.statusInit
        else -> s.statusReady
    }

    Scaffold(
        containerColor = BgDark,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(s.appTitle, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = TextPrimary)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(statusDotColor))
                            Text(statusText, style = MaterialTheme.typography.labelSmall, color = TextMuted)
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
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = SurfaceDark) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Download, null) },
                    label = { Text(s.tabDownload) }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (history.isNotEmpty()) {
                                    Badge { Text(history.size.toString()) }
                                }
                            }
                        ) {
                            Icon(Icons.Default.History, null)
                        }
                    },
                    label = { Text(s.tabHistory) }
                )
            }
        }
    ) { paddingValues ->
        Box(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            if (selectedTab == 0) {
                DownloaderTab(viewModel, currentLang, s)
            } else {
                HistoryTab(history = history, s = s, onDelete = { viewModel.removeHistoryItem(it) })
            }
        }
    }

    if (showSettings) {
        SettingsDialog(
            currentLang = currentLang,
            s = s,
            onDismiss = { showSettings = false },
            onSelectLanguage = { AppPrefs.setLanguage(it) }
        )
    }

    // Duplicate / Existing File Conflict Dialog
    state.pendingConflictFileName?.let { existingName ->
        val isAr = currentLang == AppLanguage.AR
        AlertDialog(
            onDismissRequest = { viewModel.dismissConflictDialog() },
            containerColor = SurfaceDark,
            title = {
                Text(
                    text = if (isAr) "الملف موجود مسبقاً" else "File already exists",
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
            },
            text = {
                Text(
                    text = if (isAr) {
                        "يوجد ملف بنفس الاسم ($existingName). ماذا تريد أن تفعل؟"
                    } else {
                        "A file named ($existingName) already exists. What would you like to do?"
                    },
                    color = TextMuted
                )
            },
            confirmButton = {
                Button(onClick = { viewModel.resolveConflictAndDownload(ConflictPolicy.DUPLICATE) }) {
                    Text(if (isAr) "حفظ نسخة مكررة" else "Save duplicate")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { viewModel.resolveConflictAndDownload(ConflictPolicy.OVERWRITE) }) {
                        Text(if (isAr) "استبدال" else "Replace", color = Color(0xFFF59E0B), fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = { viewModel.dismissConflictDialog() }) {
                        Text(s.cancelBtn)
                    }
                }
            }
        )
    }
}

@Composable
fun DownloaderTab(viewModel: DownloaderViewModel, lang: AppLanguage, s: AppStrings) {
    val state by viewModel.uiState.collectAsState()
    val tasks by viewModel.tasks.collectAsState()
    val clipboardManager = LocalClipboardManager.current
    var showRawError by remember { mutableStateOf(false) }
    val isAr = lang == AppLanguage.AR

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Classic URL Input Card
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceDark)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = state.url,
                    onValueChange = { viewModel.updateUrl(it, fetchImmediately = false) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(s.urlHint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true,
                    trailingIcon = {
                        if (state.url.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateUrl("") }) {
                                Icon(Icons.Default.Clear, null)
                            }
                        }
                    }
                )
                Button(
                    onClick = {
                        val pasted = clipboardManager.getText()?.text
                        if (!pasted.isNullOrBlank()) {
                            viewModel.updateUrl(pasted.trim(), fetchImmediately = true)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.ContentPaste, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.pasteBtn, fontWeight = FontWeight.Bold)
                }

                if (state.isFetchingInfo) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = AccentTeal)
                        Text(s.fetchingInfo, style = MaterialTheme.typography.bodySmall, color = AccentCyan)
                    }
                }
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
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceDark)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, badgeColor.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 58.dp, height = 52.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(badgeColor.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(extBadge, color = badgeColor, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(s.directFileDetected, fontSize = 11.sp, color = AccentCyan, fontWeight = FontWeight.Bold)
                            if (!state.directFileSizeText.isNullOrBlank()) {
                                Text(state.directFileSizeText!!, fontSize = 11.sp, color = TextPrimary, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text(state.directFileName, fontSize = 14.sp, color = TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        // Video Thumbnail Preview Card (16:9)
        state.mediaInfo?.let { info ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceDark)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                Icons.Default.VideoFile, null,
                                tint = AccentTeal.copy(alpha = 0.5f),
                                modifier = Modifier.size(48.dp).align(Alignment.Center)
                            )
                        }
                        if (info.durationSeconds > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(8.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.Black.copy(alpha = 0.72f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text("%02d:%02d".format(info.durationSeconds / 60, info.durationSeconds % 60), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Text(info.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (info.uploader.isNotBlank()) {
                        Text(info.uploader, style = MaterialTheme.typography.bodySmall, color = TextMuted)
                    }
                }
            }
        }

        // Format & Quality Options Card
        if (!state.isDirectFile) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceDark)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = state.mode == DownloadMode.VIDEO,
                            onClick = { viewModel.setMode(DownloadMode.VIDEO) },
                            label = { Text(s.videoMp4) },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = state.mode == DownloadMode.AUDIO,
                            onClick = { viewModel.setMode(DownloadMode.AUDIO) },
                            label = { Text(s.audioOnly) },
                            modifier = Modifier.weight(1f)
                        )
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
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    FilterChip(
                                        selected = selected,
                                        onClick = { viewModel.selectHeight(opt.height) },
                                        label = { Text(label) }
                                    )
                                    if (!opt.approxSizeText.isNullOrBlank()) {
                                        Text(opt.approxSizeText, fontSize = 10.sp, color = TextMuted)
                                    }
                                }
                            }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("mp3", "m4a").forEach { fmt ->
                                FilterChip(
                                    selected = state.selectedAudioFormat == fmt,
                                    onClick = { viewModel.selectAudioFormat(fmt) },
                                    label = { Text(fmt.uppercase()) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Always-enabled Download Button (never blocked by fetching info or active downloads!)
        val activeLabel = when {
            state.isDirectFile -> s.downloadFile
            state.mode == DownloadMode.AUDIO -> "${s.downloadAudio} (${state.selectedAudioFormat.uppercase()})"
            else -> {
                val q = if (state.selectedHeight != null) "${state.selectedHeight}p" else s.bestQuality
                "${s.downloadVideo} ($q)"
            }
        }
        Button(
            onClick = { viewModel.onDownloadClicked() },
            enabled = state.url.isNotBlank(),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) {
            Icon(Icons.Default.Download, null)
            Spacer(Modifier.width(8.dp))
            Text(activeLabel, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }

        // Multi-download Queue Cards with Pause / Resume / Cancel
        tasks.forEach { task ->
            val isRunning = task.status == TaskStatus.DOWNLOADING
            val isQueued = task.status == TaskStatus.QUEUED
            val isPaused = task.status == TaskStatus.PAUSED
            val isDone = task.status == TaskStatus.COMPLETED
            val isFail = task.status == TaskStatus.FAILED
            val accent = when (task.status) {
                TaskStatus.DOWNLOADING -> AccentCyan
                TaskStatus.COMPLETED -> AccentTeal
                TaskStatus.FAILED -> Color(0xFFEF4444)
                TaskStatus.QUEUED, TaskStatus.PAUSED -> Color(0xFFF59E0B)
                TaskStatus.CANCELLED -> TextMuted
            }

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceDark)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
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
                        when {
                            isRunning -> Text("${task.progress.toInt()}%", fontWeight = FontWeight.ExtraBold, color = AccentCyan)
                            isPaused -> Text(if (isAr) "متوقف مؤقتاً" else "Paused", fontSize = 11.sp, color = accent, fontWeight = FontWeight.Bold)
                            isQueued -> Text(if (isAr) "بالانتظار" else "Queued", fontSize = 11.sp, color = accent, fontWeight = FontWeight.Bold)
                            isDone -> Text("✓", fontWeight = FontWeight.ExtraBold, color = AccentTeal, fontSize = 16.sp)
                        }
                        IconButton(
                            onClick = {
                                if (isRunning || isQueued || isPaused) viewModel.cancelTask(task.id) else viewModel.dismissTask(task.id)
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Default.Clear, null, tint = TextMuted, modifier = Modifier.size(16.dp))
                        }
                    }

                    if (isRunning || isPaused || isQueued) {
                        LinearProgressIndicator(
                            progress = { (task.progress / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(6.dp)),
                            color = accent
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${s.speedLabel}: ${task.speedText}", fontSize = 12.sp, color = TextPrimary)
                            Text("${s.sizeLabel}: ${task.sizeText}", fontSize = 12.sp, color = TextPrimary)
                        }
                        if (isRunning || isPaused) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                if (isRunning) {
                                    TextButton(onClick = { viewModel.pauseTask(task.id) }) {
                                        Icon(Icons.Default.Pause, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (isAr) "إيقاف مؤقت" else "Pause")
                                    }
                                } else {
                                    TextButton(onClick = { viewModel.resumeTask(task.id) }) {
                                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (isAr) "استكمال" else "Resume", color = AccentTeal)
                                    }
                                }
                            }
                        }
                    } else if (isDone) {
                        Text("${s.savedPrefix} ${AppPrefs.saveLocationLabel.value}", fontSize = 12.sp, color = AccentTeal)
                    } else if (isFail && task.errorSummary != null) {
                        Text(task.errorSummary, fontSize = 12.sp, color = Color(0xFFFECACA))
                    }
                }
            }
        }

        // Clean Error Card
        val errSummary = state.errorSummary
        if (errSummary != null) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(errSummary, color = MaterialTheme.colorScheme.onErrorContainer, fontSize = 13.sp)
                    val errRaw = state.errorRaw
                    if (!errRaw.isNullOrBlank()) {
                        Text(
                            text = if (showRawError) s.hideDetails else s.showDetails,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { showRawError = !showRawError }
                        )
                        AnimatedVisibility(visible = showRawError) {
                            Text(errRaw, color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f), fontSize = 11.sp)
                        }
                    }
                }
            }
        }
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
                Icon(Icons.Default.History, null, modifier = Modifier.size(48.dp), tint = AccentTeal.copy(alpha = 0.5f))
                Spacer(Modifier.height(8.dp))
                Text(s.emptyHistory, color = TextMuted)
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(history, key = { it.id }) { item ->
            val (badgeBg, badgeFg, badgeText) = when (item.itemType) {
                MediaItemType.AUDIO -> Triple(Color(0xFF3B2F63), Color(0xFFC4B5FD), s.badgeAudio)
                MediaItemType.FILE -> Triple(Color(0xFF1E3A5F), Color(0xFF93C5FD), s.badgeFile)
                MediaItemType.VIDEO -> Triple(Color(0xFF0D3D38), AccentTeal, s.badgeVideo)
            }
            Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = SurfaceDark)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(badgeBg).padding(horizontal = 8.dp, vertical = 2.dp)) {
                            Text(badgeText, color = badgeFg, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(item.modeLabel, fontSize = 12.sp, color = AccentCyan)
                        Spacer(Modifier.weight(1f))
                        Text(dateFormat.format(Date(item.timestampMs)), fontSize = 11.sp, color = TextMuted)
                    }
                    Text(item.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDialog(
    currentLang: AppLanguage,
    s: AppStrings,
    onDismiss: () -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit
) {
    val context = LocalContext.current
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
        containerColor = SurfaceDark,
        title = { Text(s.settingsTitle, fontWeight = FontWeight.Bold, color = TextPrimary) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.FolderOpen, null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                        Text("${s.saveFolderLabel}: ", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(saveLabel, fontSize = 12.sp, color = AccentTeal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppPrefs.PRESET_FOLDERS.forEach { preset ->
                            FilterChip(
                                selected = customUri == null && activePreset == preset,
                                onClick = { AppPrefs.selectPresetFolder(preset) },
                                label = { Text(preset, fontSize = 11.sp) }
                            )
                        }
                    }
                    OutlinedButton(onClick = { folderPicker.launch(null) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(s.changeFolderBtn, fontSize = 12.sp)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.languageLabel, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
