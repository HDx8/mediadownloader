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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val viewModel: DownloaderViewModel by viewModels()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* تم التعامل مع إذن الإشعارات */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(intent)

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        primary = Color(0xFF00C2A8),
                        onPrimary = Color(0xFF00211B),
                        secondary = Color(0xFF4DD0E1),
                        background = Color(0xFF0F172A),
                        surface = Color(0xFF1E293B),
                        onBackground = Color(0xFFF1F5F9),
                        onSurface = Color(0xFFF1F5F9)
                    )
                ) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        MediaSaverMainScaffold(viewModel)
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
fun MediaSaverMainScaffold(viewModel: DownloaderViewModel) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val state by viewModel.uiState.collectAsState()
    val dlState by viewModel.downloadState.collectAsState()
    val history by viewModel.history.collectAsState()
    val engineReady by MediaSaverApp.engineReady.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("محمّل الوسائط", fontWeight = FontWeight.Bold)
                        Text(
                            text = if (engineReady) "المحرك جاهز • يدعم التحميل بالخلفية" else "جاري تهيئة المحرك...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                actions = {
                    if (selectedTab == 1 && history.isNotEmpty()) {
                        IconButton(onClick = { viewModel.clearHistory() }) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = "مسح السجل")
                        }
                    }
                    IconButton(
                        onClick = { viewModel.updateEngine() },
                        enabled = !state.isUpdatingEngine && !dlState.isDownloading
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث المحرك")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Download, contentDescription = null) },
                    label = { Text("التحميل") }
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
                            Icon(Icons.Default.History, contentDescription = null)
                        }
                    },
                    label = { Text("المحفوظات") }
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
                DownloaderTab(viewModel)
            } else {
                HistoryTab(
                    history = history,
                    onDelete = { viewModel.removeHistoryItem(it) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloaderTab(viewModel: DownloaderViewModel) {
    val state by viewModel.uiState.collectAsState()
    val dlState by viewModel.downloadState.collectAsState()
    val initError by MediaSaverApp.initError.collectAsState()
    val clipboardManager = LocalClipboardManager.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (initError != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Text(
                    text = initError ?: "",
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }

        // بطاقة إدخال الرابط وجلب الدقات تلقائياً
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "رابط الفيديو أو التغريدة",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                OutlinedTextField(
                    value = state.url,
                    onValueChange = { viewModel.updateUrl(it, fetchImmediately = false) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("الصق الرابط هنا وستظهر الدقات تلقائياً") },
                    singleLine = true,
                    trailingIcon = {
                        if (state.url.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateUrl("") }) {
                                Icon(Icons.Default.Clear, contentDescription = "مسح")
                            }
                        }
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val pasted = clipboardManager.getText()?.text
                            if (!pasted.isNullOrBlank()) {
                                viewModel.updateUrl(pasted.trim(), fetchImmediately = true)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("لصق وجلب الدقات")
                    }

                    OutlinedButton(
                        onClick = { viewModel.fetchMediaInfo(isAuto = false) },
                        enabled = !state.isFetchingInfo && state.url.isNotBlank()
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تحديث")
                    }
                }

                if (state.isFetchingInfo) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = "جاري قراءة معلومات المقطع والدقات المتاحة...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }
        }

        // بطاقة معلومات الفيديو
        state.mediaInfo?.let { info ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(info.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (info.uploader.isNotBlank()) {
                        Text(
                            text = "القناة / الحساب: ${info.uploader}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    if (info.durationSeconds > 0) {
                        val min = info.durationSeconds / 60
                        val sec = info.durationSeconds % 60
                        Text(
                            text = "المدة: %d:%02d".format(min, sec),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        // خيارات التحميل (فيديو / صوت فقط والدقات المتاحة)
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "خيارات التحميل",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = state.mode == DownloadMode.VIDEO,
                        onClick = { viewModel.setMode(DownloadMode.VIDEO) },
                        label = { Text("فيديو (MP4)") },
                        leadingIcon = { Icon(Icons.Default.VideoFile, null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = state.mode == DownloadMode.AUDIO,
                        onClick = { viewModel.setMode(DownloadMode.AUDIO) },
                        label = { Text("صوت فقط") },
                        leadingIcon = { Icon(Icons.Default.AudioFile, null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (state.mode == DownloadMode.VIDEO) {
                    val options = state.mediaInfo?.qualities?.ifEmpty { null } ?: listOf(
                        QualityOption("أفضل جودة", null),
                        QualityOption("1080p", 1080),
                        QualityOption("720p", 720),
                        QualityOption("480p", 480),
                        QualityOption("360p", 360)
                    )
                    Text(
                        text = if (state.mediaInfo != null) "الدقات المتاحة لهذا المقطع:" else "الدقة الافتراضية (تتحدث تلقائياً بعد لصق الرابط):",
                        style = MaterialTheme.typography.bodySmall
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        options.forEach { option ->
                            FilterChip(
                                selected = state.selectedQuality.label == option.label,
                                onClick = { viewModel.selectQuality(option) },
                                label = { Text(option.label) }
                            )
                        }
                    }
                } else {
                    Text("صيغة الصوت:", style = MaterialTheme.typography.bodySmall)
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

        // زر التحميل في الخلفية وشريط التقدم
        if (dlState.isDownloading) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "جاري التحميل في الخلفية: ${dlState.activeTitle}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    LinearProgressIndicator(
                        progress = { (dlState.progress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "${dlState.progress.toInt()}% — ${dlState.statusText}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedButton(
                        onClick = { viewModel.cancelDownload() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("إلغاء التحميل")
                    }
                }
            }
        } else {
            Button(
                onClick = { viewModel.startBackgroundDownload() },
                enabled = state.url.isNotBlank() && !state.isFetchingInfo,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Download, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (state.mode == DownloadMode.AUDIO) {
                        "تحميل الصوت (${state.selectedAudioFormat.uppercase()})"
                    } else {
                        "تحميل الفيديو (${state.selectedQuality.label})"
                    },
                    fontWeight = FontWeight.Bold
                )
            }
        }

        val activeError = state.errorMessage ?: dlState.errorMessage
        activeError?.let { err ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Text(
                    text = err,
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }

        val activeSuccess = state.successMessage ?: dlState.successMessage
        activeSuccess?.let { ok ->
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                )
            ) {
                Text(
                    text = ok,
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun HistoryTab(
    history: List<DownloadRecord>,
    onDelete: (String) -> Unit
) {
    val context = LocalContext.current
    val dateFormat = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()) }

    if (history.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                )
                Spacer(Modifier.height(8.dp))
                Text("لا توجد تحميلات في السجل بعد", style = MaterialTheme.typography.bodyMedium)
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
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${item.modeLabel} • ${dateFormat.format(Date(item.timestampMs))}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = {
                            openFile(context, item.filePath, isShare = false)
                        }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("فتح")
                        }
                        TextButton(onClick = {
                            openFile(context, item.filePath, isShare = true)
                        }) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("مشاركة")
                        }
                        IconButton(onClick = { onDelete(item.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "حذف من السجل")
                        }
                    }
                }
            }
        }
    }
}

private fun openFile(context: android.content.Context, path: String, isShare: Boolean) {
    val file = File(path)
    if (!file.exists() || !file.isFile) {
        Toast.makeText(context, "الملف غير موجود أو تم نقله", Toast.LENGTH_SHORT).show()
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
        context.startActivity(
            Intent.createChooser(intent, if (isShare) "مشاركة الملف" else "فتح بواسطة")
        )
    } catch (e: Exception) {
        Toast.makeText(context, "تعذّر فتح الملف: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
    }
}
