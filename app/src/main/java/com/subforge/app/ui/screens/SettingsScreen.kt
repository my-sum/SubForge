package com.subforge.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.subforge.app.SubForgeApplication
import com.subforge.app.data.model.PromptTemplateFormat
import com.subforge.app.data.model.TranslationTone
import com.subforge.app.ui.viewmodel.ModelsViewModel
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(app: SubForgeApplication) {
    val vm: ModelsViewModel = viewModel(factory = ModelsViewModel.factory(app))
    val settings by vm.settings.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("离线翻译与推理参数", fontWeight = FontWeight.Bold) })
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Translation Tone
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("翻译风格与尺度策略", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        TranslationTone.entries.forEach { tone ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = settings.tone == tone,
                                    onClick = { vm.updateSettings { it.copy(tone = tone) } }
                                )
                                Column(Modifier.padding(start = 6.dp)) {
                                    Text(tone.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text(
                                        tone.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Prompt Template Format
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("提示词模板（自定义 GGUF 适配）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PromptTemplateFormat.entries.forEach { fmt ->
                                FilterChip(
                                    selected = settings.promptFormat == fmt,
                                    onClick = { vm.updateSettings { it.copy(promptFormat = fmt) } },
                                    label = { Text(fmt.label) }
                                )
                            }
                        }
                    }
                }
            }

            // Inference & Context Tuning
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("上下文与性能调优", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))

                        Text("每批翻译句数：${settings.batchSize} 句（2小时长视频 1.8B 推荐 8 句，7B 推荐 6 句）", style = MaterialTheme.typography.bodySmall)
                        Slider(
                            value = settings.batchSize.toFloat(),
                            onValueChange = { v -> vm.updateSettings { it.copy(batchSize = v.roundToInt()) } },
                            valueRange = 1f..12f,
                            steps = 10
                        )

                        Text("滑动上下文参考：前 ${settings.contextWindow} 句（保证称谓/人称一致）", style = MaterialTheme.typography.bodySmall)
                        Slider(
                            value = settings.contextWindow.toFloat(),
                            onValueChange = { v -> vm.updateSettings { it.copy(contextWindow = v.roundToInt()) } },
                            valueRange = 0f..6f,
                            steps = 5
                        )

                        Text("采样温度 Temperature：${String.format("%.2f", settings.temperature)}（推荐 0.15–0.30）", style = MaterialTheme.typography.bodySmall)
                        Slider(
                            value = settings.temperature,
                            onValueChange = { v -> vm.updateSettings { it.copy(temperature = v) } },
                            valueRange = 0f..0.8f
                        )

                        Text("CPU 推理线程数：${settings.cpuThreads} 线程（骁龙 8 Gen 3 推荐 6 线程）", style = MaterialTheme.typography.bodySmall)
                        Slider(
                            value = settings.cpuThreads.toFloat(),
                            onValueChange = { v -> vm.updateSettings { it.copy(cpuThreads = v.roundToInt()) } },
                            valueRange = 2f..8f,
                            steps = 5
                        )

                        Text("Silero VAD 灵敏度阈值：${String.format("%.2f", settings.vadThreshold)}（背景音乐大时可调高至 0.55）", style = MaterialTheme.typography.bodySmall)
                        Slider(
                            value = settings.vadThreshold,
                            onValueChange = { v -> vm.updateSettings { it.copy(vadThreshold = v) } },
                            valueRange = 0.25f..0.75f
                        )
                    }
                }
            }

            // Custom Glossary
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("自定义术语表 / 人名表（可选）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "每行一条，例如：さくら->樱 或 Senpai->学长，将自动注入本地翻译提示词。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = settings.glossaryText,
                            onValueChange = { txt -> vm.updateSettings { it.copy(glossaryText = txt) } },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(130.dp),
                            placeholder = { Text("例如：\n先輩->前辈\nお兄ちゃん->哥哥") }
                        )
                    }
                }
            }
        }
    }
}
