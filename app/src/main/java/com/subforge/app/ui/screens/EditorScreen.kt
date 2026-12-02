package com.subforge.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.subforge.app.SubForgeApplication
import com.subforge.app.data.model.LanguageOption
import com.subforge.app.data.model.SubtitleCue
import com.subforge.app.data.model.SubtitleDisplayMode
import com.subforge.app.data.model.SubtitleStyle
import com.subforge.app.data.srt.SrtCodec
import com.subforge.app.ui.viewmodel.EditorViewModel
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    app: SubForgeApplication,
    projectId: Long,
    onNavigateBack: () -> Unit,
    onOpenModels: () -> Unit
) {
    val vm: EditorViewModel = viewModel(
        key = "editor_$projectId",
        factory = EditorViewModel.factory(app, projectId)
    )
    val project by vm.project.collectAsStateWithLifecycle()
    val cues by vm.cues.collectAsStateWithLifecycle()
    val style by vm.subtitleStyle.collectAsStateWithLifecycle()
    val taskState by vm.taskState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    var playbackPosMs by remember { mutableLongStateOf(0L) }
    var editingCue by remember { mutableStateOf<SubtitleCue?>(null) }
    var showStyleDialog by remember { mutableStateOf(false) }
    var showTrimDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var pendingSrtExportMode by remember { mutableStateOf(SubtitleDisplayMode.BILINGUAL_TRANSLATED_TOP) }

    val importSrtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importSrtFromUri(uri)
    }

    val exportSrtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        if (uri != null) vm.exportSrtToUri(uri, pendingSrtExportMode)
    }

    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context).build()
    }

    val videoUriStr = project?.videoUri
    LaunchedEffect(videoUriStr) {
        if (!videoUriStr.isNullOrBlank()) {
            exoPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(videoUriStr)))
            exoPlayer.prepare()
        }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            playbackPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            delay(80L)
        }
    }

    DisposableEffect(Unit) {
        onDispose { exoPlayer.release() }
    }

    val activeCue = remember(cues, playbackPosMs) {
        cues.firstOrNull { it.isActiveAt(playbackPosMs) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        project?.title ?: "字幕工作台",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                actions = {
                    IconButton(onClick = { importSrtLauncher.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Default.FileUpload, contentDescription = "导入 SRT")
                    }
                    IconButton(onClick = { showTrimDialog = true }) {
                        Icon(Icons.Default.ContentCut, contentDescription = "裁剪首尾")
                    }
                    IconButton(onClick = { showStyleDialog = true }) {
                        Icon(Icons.Default.Palette, contentDescription = "字幕样式")
                    }
                    IconButton(onClick = { showExportDialog = true }) {
                        Icon(
                            Icons.Default.SaveAlt,
                            contentDescription = "导出",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { vm.addCueAt(playbackPosMs) },
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary
            ) {
                Icon(Icons.Default.Add, contentDescription = "在当前时间插入字幕")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 1. Live Video Player + Real-time Bilingual Subtitle Preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black)
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            useController = true
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                if (activeCue != null) {
                    LiveSubtitlePreviewOverlay(
                        cue = activeCue,
                        style = style,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 44.dp, start = 16.dp, end = 16.dp)
                    )
                }
            }

            // 2. Language Pair & One-Click Offline Pipeline Bar
            val currentProj = project
            if (currentProj != null) {
                LanguageAndActionBar(
                    sourceLang = currentProj.sourceLanguage,
                    targetLang = currentProj.targetLanguage,
                    isBusy = taskState.isRunning,
                    onLangChange = vm::updateLanguages,
                    onTranscribe = vm::runTranscribeOnly,
                    onTranslate = { vm.runTranslateOnly(forceRetranslate = false) },
                    onOneClick = vm::runTranscribeAndTranslate
                )
            }

            // 3. Running Task Progress / Result Notice Banner
            if (taskState.isRunning) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                taskState.message,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = vm::cancelActiveTask) {
                                Text("取消", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        LinearProgressIndicator(
                            progress = { taskState.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            } else if (!taskState.lastError.isNullOrBlank() || !taskState.lastSuccess.isNullOrBlank()) {
                val isErr = !taskState.lastError.isNullOrBlank()
                Surface(
                    color = if (isErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isErr) taskState.lastError!! else taskState.lastSuccess!!,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        if (isErr && taskState.lastError!!.contains("模型")) {
                            TextButton(onClick = onOpenModels) { Text("去下载") }
                        }
                        IconButton(onClick = vm::dismissNotice, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "关闭")
                        }
                    }
                }
            }

            HorizontalDivider()

            // 4. Subtitle Cue Timeline List
            if (cues.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "暂无字幕条目",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "点击上方「识别字幕」或「一键双语」全离线生成，或点击右上角图标导入已有 .srt/.vtt 字幕",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 84.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(cues, key = { it.id }) { cue ->
                        val isPlayingThis = activeCue?.id == cue.id
                        CueRowCard(
                            cue = cue,
                            isHighlighted = isPlayingThis,
                            isBusy = taskState.isRunning,
                            onSeek = {
                                exoPlayer.seekTo(cue.startMs)
                                exoPlayer.play()
                            },
                            onEdit = { editingCue = cue },
                            onRetranslate = { vm.retranslateSingleCue(cue.id) },
                            onMergeNext = { vm.mergeCueWithNext(cue) },
                            onDelete = { vm.deleteCue(cue.id) }
                        )
                    }
                }
            }
        }
    }

    // Cue Editor Dialog
    editingCue?.let { targetCue ->
        CueEditDialog(
            cue = targetCue,
            onDismiss = { editingCue = null },
            onSave = { updated ->
                vm.updateCue(updated)
                editingCue = null
            }
        )
    }

    // Style Customizer Dialog
    if (showStyleDialog) {
        StyleSettingsDialog(
            style = style,
            onUpdate = vm::updateSubtitleStyle,
            onDismiss = { showStyleDialog = false }
        )
    }

    // Trim Range Dialog
    if (showTrimDialog && project != null) {
        TrimRangeDialog(
            durationMs = project!!.durationMs.coerceAtLeast(1000L),
            clipStartMs = project!!.clipStartMs,
            clipEndMs = if (project!!.clipEndMs > 0L) project!!.clipEndMs else project!!.durationMs,
            onSave = { start, end ->
                vm.updateClipRange(start, end)
                showTrimDialog = false
            },
            onDismiss = { showTrimDialog = false }
        )
    }

    // Export Dialog (SRT or Hard-Sub MP4)
    if (showExportDialog) {
        ExportDialog(
            currentMode = style.displayMode,
            cueCount = cues.size,
            onExportHardSubMp4 = {
                showExportDialog = false
                vm.exportHardSubMp4()
            },
            onExportSrt = { mode ->
                showExportDialog = false
                pendingSrtExportMode = mode
                val name = "${project?.title ?: "subtitles"}.srt"
                exportSrtLauncher.launch(name)
            },
            onRetranslateAll = {
                showExportDialog = false
                vm.runTranslateOnly(forceRetranslate = true)
            },
            onDismiss = { showExportDialog = false }
        )
    }
}

@Composable
private fun LiveSubtitlePreviewOverlay(
    cue: SubtitleCue,
    style: SubtitleStyle,
    modifier: Modifier = Modifier
) {
    val orig = cue.originalText.trim()
    val trans = cue.translatedText.trim()
    val (primary, secondary) = when (style.displayMode) {
        SubtitleDisplayMode.ORIGINAL_ONLY -> orig to ""
        SubtitleDisplayMode.TRANSLATED_ONLY -> trans.ifBlank { orig } to ""
        SubtitleDisplayMode.BILINGUAL_TRANSLATED_TOP -> (trans.ifBlank { orig }) to (if (trans.isNotBlank()) orig else "")
        SubtitleDisplayMode.BILINGUAL_ORIGINAL_TOP -> orig to trans
    }
    if (primary.isBlank() && secondary.isBlank()) return

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(style.backgroundColorArgb).copy(alpha = style.backgroundAlpha))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (primary.isNotBlank()) {
            Text(
                text = primary,
                color = Color(style.primaryTextColorArgb),
                fontSize = (style.primaryTextSizeSp * 0.72f).coerceIn(11f, 22f).sp,
                fontWeight = if (style.boldPrimary) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.Center
            )
        }
        if (secondary.isNotBlank()) {
            Text(
                text = secondary,
                color = Color(style.secondaryTextColorArgb),
                fontSize = (style.secondaryTextSizeSp * 0.72f).coerceIn(9f, 18f).sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun LanguageAndActionBar(
    sourceLang: String,
    targetLang: String,
    isBusy: Boolean,
    onLangChange: (String, String) -> Unit,
    onTranscribe: () -> Unit,
    onTranslate: () -> Unit,
    onOneClick: () -> Unit
) {
    var expandSrc by remember { mutableStateOf(false) }
    var expandDst by remember { mutableStateOf(false) }
    val srcOpt = LanguageOption.fromCode(sourceLang)
    val dstOpt = LanguageOption.fromCode(targetLang)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box {
                OutlinedButton(onClick = { expandSrc = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                    Text("原声: ${srcOpt.displayName}", style = MaterialTheme.typography.labelMedium)
                }
                DropdownMenu(expanded = expandSrc, onDismissRequest = { expandSrc = false }) {
                    LanguageOption.entries.forEach { opt ->
                        DropdownMenuItem(
                            text = { Text(opt.displayName) },
                            onClick = {
                                expandSrc = false
                                onLangChange(opt.code, targetLang)
                            }
                        )
                    }
                }
            }
            Text("→", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Box {
                OutlinedButton(onClick = { expandDst = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                    Text("译文: ${dstOpt.displayName}", style = MaterialTheme.typography.labelMedium)
                }
                DropdownMenu(expanded = expandDst, onDismissRequest = { expandDst = false }) {
                    LanguageOption.entries.filter { it != LanguageOption.AUTO }.forEach { opt ->
                        DropdownMenuItem(
                            text = { Text(opt.displayName) },
                            onClick = {
                                expandDst = false
                                onLangChange(sourceLang, opt.code)
                            }
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onTranscribe,
                enabled = !isBusy,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("识别字幕", style = MaterialTheme.typography.labelMedium)
            }
            OutlinedButton(
                onClick = onTranslate,
                enabled = !isBusy,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.Translate, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("本地翻译", style = MaterialTheme.typography.labelMedium)
            }
            Button(
                onClick = onOneClick,
                enabled = !isBusy,
                modifier = Modifier.weight(1.15f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("一键双语", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun CueRowCard(
    cue: SubtitleCue,
    isHighlighted: Boolean,
    isBusy: Boolean,
    onSeek: () -> Unit,
    onEdit: () -> Unit,
    onRetranslate: () -> Unit,
    onMergeNext: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSeek),
        colors = CardDefaults.cardColors(
            containerColor = if (isHighlighted) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "#${cue.cueIndex}  ${SrtCodec.formatShortTime(cue.startMs)} → ${SrtCodec.formatShortTime(cue.endMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isHighlighted) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                )
                Row {
                    IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = "编辑", modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onRetranslate, enabled = !isBusy, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "单句重译", modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onMergeNext, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.MergeType, contentDescription = "与下句合并", modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Default.DeleteOutline,
                            contentDescription = "删除",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            if (cue.translatedText.isNotBlank()) {
                Text(
                    cue.translatedText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
            }
            Text(
                cue.originalText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CueEditDialog(
    cue: SubtitleCue,
    onDismiss: () -> Unit,
    onSave: (SubtitleCue) -> Unit
) {
    var orig by remember(cue) { mutableStateOf(cue.originalText) }
    var trans by remember(cue) { mutableStateOf(cue.translatedText) }
    var startMs by remember(cue) { mutableLongStateOf(cue.startMs) }
    var endMs by remember(cue) { mutableLongStateOf(cue.endMs) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑字幕 #${cue.cueIndex}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("开始 ${SrtCodec.formatShortTime(startMs)}", style = MaterialTheme.typography.labelMedium)
                    Row {
                        TextButton(onClick = { startMs = (startMs - 250L).coerceAtLeast(0L) }) { Text("-0.25s") }
                        TextButton(onClick = { startMs = (startMs + 250L).coerceAtMost(endMs - 200L) }) { Text("+0.25s") }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("结束 ${SrtCodec.formatShortTime(endMs)}", style = MaterialTheme.typography.labelMedium)
                    Row {
                        TextButton(onClick = { endMs = (endMs - 250L).coerceAtLeast(startMs + 200L) }) { Text("-0.25s") }
                        TextButton(onClick = { endMs += 250L }) { Text("+0.25s") }
                    }
                }
                OutlinedTextField(
                    value = orig,
                    onValueChange = { orig = it },
                    label = { Text("原文字幕") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = trans,
                    onValueChange = { trans = it },
                    label = { Text("译文字幕") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(cue.copy(startMs = startMs, endMs = endMs, originalText = orig.trim(), translatedText = trans.trim()))
            }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyleSettingsDialog(
    style: SubtitleStyle,
    onUpdate: ((SubtitleStyle) -> SubtitleStyle) -> Unit,
    onDismiss: () -> Unit
) {
    val colorPresets = listOf(
        "纯白" to 0xFFFFFFFFL,
        "暖黄" to 0xFFFACC15L,
        "天青" to 0xFF38BDF8L,
        "浅绿" to 0xFF4ADE80L
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("字幕排版与样式") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("显示模式", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SubtitleDisplayMode.entries.forEach { mode ->
                        FilterChip(
                            selected = style.displayMode == mode,
                            onClick = { onUpdate { it.copy(displayMode = mode) } },
                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Text("主字幕颜色", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    colorPresets.forEach { (label, argb) ->
                        FilterChip(
                            selected = style.primaryTextColorArgb == argb,
                            onClick = { onUpdate { it.copy(primaryTextColorArgb = argb) } },
                            label = { Text(label) }
                        )
                    }
                }
                Text("主字号：${style.primaryTextSizeSp.toInt()} sp", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = style.primaryTextSizeSp,
                    onValueChange = { v -> onUpdate { it.copy(primaryTextSizeSp = v) } },
                    valueRange = 14f..36f
                )
                Text("副字号：${style.secondaryTextSizeSp.toInt()} sp", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = style.secondaryTextSizeSp,
                    onValueChange = { v -> onUpdate { it.copy(secondaryTextSizeSp = v) } },
                    valueRange = 10f..28f
                )
                Text("描边粗细：${String.format("%.1f", style.strokeWidthPx)} px", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = style.strokeWidthPx,
                    onValueChange = { v -> onUpdate { it.copy(strokeWidthPx = v) } },
                    valueRange = 0f..10f
                )
                Text("背景遮罩透明度：${(style.backgroundAlpha * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = style.backgroundAlpha,
                    onValueChange = { v -> onUpdate { it.copy(backgroundAlpha = v) } },
                    valueRange = 0f..0.85f
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("主字幕加粗", style = MaterialTheme.typography.bodySmall)
                    Switch(
                        checked = style.boldPrimary,
                        onCheckedChange = { b -> onUpdate { it.copy(boldPrimary = b) } }
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("完成") }
        }
    )
}

@Composable
private fun TrimRangeDialog(
    durationMs: Long,
    clipStartMs: Long,
    clipEndMs: Long,
    onSave: (Long, Long) -> Unit,
    onDismiss: () -> Unit
) {
    var startSec by remember { mutableStateOf(clipStartMs / 1000f) }
    var endSec by remember { mutableStateOf(clipEndMs.coerceAtLeast(1000L) / 1000f) }
    val maxSec = (durationMs / 1000f).coerceAtLeast(1f)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("裁剪识别与导出区间") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("起点：${SrtCodec.formatShortTime((startSec * 1000).toLong())}")
                Slider(
                    value = startSec.coerceIn(0f, maxSec),
                    onValueChange = { startSec = it.coerceAtMost(endSec - 0.5f).coerceAtLeast(0f) },
                    valueRange = 0f..maxSec
                )
                Text("终点：${SrtCodec.formatShortTime((endSec * 1000).toLong())}")
                Slider(
                    value = endSec.coerceIn(0f, maxSec),
                    onValueChange = { endSec = it.coerceAtLeast(startSec + 0.5f).coerceAtMost(maxSec) },
                    valueRange = 0f..maxSec
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave((startSec * 1000).toLong(), (endSec * 1000).toLong()) }) {
                Text("应用区间")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun ExportDialog(
    currentMode: SubtitleDisplayMode,
    cueCount: Int,
    onExportHardSubMp4: () -> Unit,
    onExportSrt: (SubtitleDisplayMode) -> Unit,
    onRetranslateAll: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导出与批处理 ($cueCount 条字幕)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onExportHardSubMp4,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("压制硬字幕 MP4（硬件编码 · 直存相册）")
                }
                OutlinedButton(
                    onClick = { onExportSrt(currentMode) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("导出软字幕 .SRT（${currentMode.label}）")
                }
                OutlinedButton(
                    onClick = { onExportSrt(SubtitleDisplayMode.TRANSLATED_ONLY) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("导出仅译文 .SRT")
                }
                OutlinedButton(
                    onClick = onRetranslateAll,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("强制重新翻译全部字幕（切换模型/风格后）")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}
