package com.taptech.mediasaver

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val viewModel: DownloaderViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        primary = androidx.compose.ui.graphics.Color(0xFF00C2A8),
                        onPrimary = androidx.compose.ui.graphics.Color(0xFF00211B),
                        secondary = androidx.compose.ui.graphics.Color(0xFF4DD0E1),
                        background = androidx.compose.ui.graphics.Color(0xFF0F172A),
                        surface = androidx.compose.ui.graphics.Color(0xFF1E293B),
                        onBackground = androidx.compose.ui.graphics.Color(0xFFF1F5F9),
                        onSurface = androidx.compose.ui.graphics.Color(0xFFF1F5F9)
                    )
                ) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        MediaSaverScreen(viewModel)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                val urlRegex = Regex("https?://\\S+")
                val foundUrl = urlRegex.find(sharedText)?.value ?: sharedText.trim()
                viewModel.updateUrl(foundUrl)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MediaSaverScreen(viewModel: DownloaderViewModel) {
    val state by viewModel.uiState.collectAsState()
    val engineReady by MediaSaverApp.engineReady.collectAsState()
    val initError by MediaSaverApp.initError.collectAsState()
    val clipboardManager = LocalClipboardManager.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("محمّل الوسائط", fontWeight = FontWeight.Bold)
                        Text(
                            text = if (engineReady) "المحرك جاهز (يوتيوب • إكس • وغيرها)" else "جاري تهيئة المحرك...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.updateEngine() },
                        enabled = !state.isUpdatingEngine && !state.isDownloading
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "تحديث المحرك"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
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

            // حقل إدخال الرابط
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
                        onValueChange = { viewModel.updateUrl(it) },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("https://youtube.com/... أو https://x.com/...") },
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
                        OutlinedButton(
                            onClick = {
                                val pasted = clipboardManager.getText()?.text
                                if (!pasted.isNullOrBlank()) viewModel.updateUrl(pasted.trim())
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("لصق")
                        }

                        Button(
                            onClick = { viewModel.fetchMediaInfo() },
                            enabled = !state.isFetchingInfo && !state.isDownloading && state.url.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.isFetchingInfo) "جاري الفحص..." else "جلب الدقات")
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

            // اختيار النوع (فيديو / صوت فقط) والدقة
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
                        Text("الدقة المطلوبة:", style = MaterialTheme.typography.bodySmall)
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

            // زر التحميل والتقدم
            if (state.isDownloading) {
                LinearProgressIndicator(
                    progress = { (state.progress / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "${state.progress.toInt()}% — ${state.statusMessage}",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(
                    onClick = { viewModel.cancelDownload() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("إلغاء التحميل")
                }
            } else {
                Button(
                    onClick = { viewModel.startDownload() },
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

            state.errorMessage?.let { err ->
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

            state.successMessage?.let { ok ->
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
}
