# SubForge 架构设计文档

## 1. 设计目标与硬件适配

SubForge 是一款基于 **AndroidX Media3** 轻量自研的全离线视频字幕生成、本地大模型翻译与硬字幕压制工具，针对 **荣耀 Magic6 Pro（`BVL-AN16` · 骁龙 8 Gen 3 · 16GB LPDDR5X · 1TB 存储 · MagicOS 10 / Android 16）** 以及 8GB+ 主流安卓机型做了专项工程优化：

- **Android 15/16 原生兼容**：CMake 链接参数与 APK 打包开启 **16KB ELF 页对齐**（`-Wl,-z,max-page-size=16384` + `useLegacyPackaging = false`），前台服务符合 `FOREGROUND_SERVICE_MEDIA_PROCESSING` 规范。
- **零 FFmpeg、零 GPL 传染**：音频解码使用 Android 原生 `MediaExtractor + MediaCodec`，硬字幕压制使用官方 `Media3 Transformer + OverlayEffect + BitmapOverlay` 走硬件编解码。
- **零云端依赖、零云端审查**：语音识别（`sherpa-onnx`）与翻译推理（`llama.cpp`）全部运行在手机本地 CPU（ARM64 NEON + KleidiAI），支持国内 `hf-mirror.com` 镜像下载及从手机存储直接导入任意 `.gguf` 翻译模型。

## 2. 内存隔离串行流水线

为避免同时常驻 ONNX 与 GGUF 权重导致内存吃紧或被系统杀后台，任务由 `SubtitlePipelineOrchestrator` 严格串行调度：

```mermaid
flowchart TD
    A["导入视频 / SAF URI"] --> B["AudioExtractor (MediaCodec -> 16kHz Mono PCM)"]
    B --> C["Silero VAD v5 人声切分 (消除静音/BGM幻觉)"]
    C --> D["sherpa-onnx ASR (SenseVoiceSmall / Whisper Turbo)"]
    D --> E["写入 Room 数据库 & 立即释放 ONNX 原生内存"]
    E --> F["llama.cpp JNI 加载 GGUF 模型 (HY-MT1.5 / Sakura / Custom)"]
    F --> G["滑动上下文批量翻译 (每批5句+前3句语境, 逐条落盘支持断点续翻)"]
    G --> H["立即卸载 GGUF 释放全部 C++ 内存"]
    H --> I["ExoPlayer 实时预览 / 字幕编辑 / 导出 SRT"]
    I --> J["Media3 Transformer + 缓存式 BitmapOverlay 硬件压制 MP4 -> 相册"]
```

## 3. 核心模块清单

| 模块路径 | 职责 |
| :--- | :--- |
| `app/src/main/cpp/llama_jni.cpp` | 基于现代 `llama.cpp` C API 的 JNI 桥接，含 KV 内存清理、分块 Prefill、防复读采样链、停止词检测与即时取消 |
| `engine/audio/AudioExtractor.kt` | 原生 `MediaExtractor + MediaCodec` 解码与线性重采样至 16kHz 单声道 PCM，支持裁剪区间与旋转元数据修正 |
| `engine/asr/SherpaOnnxAsrEngine.kt` | Silero VAD 切分 + SenseVoiceSmall / Whisper Large-v3-Turbo 离线识别 + 常见幻觉句过滤 |
| `engine/translate/TranslationPrompts.kt` | 针对 HY-MT1.5、SakuraLLM、ChatML、Gemma 的专用提示词模板，支持忠实直译无审查、自定义术语表及 `<think>` 清洗 |
| `engine/translate/SubtitleTranslator.kt` | 上下文滑动窗口批翻 + 编号严格对齐解析 + 漏句自动降级单句重翻 |
| `engine/media/SubtitleBitmapOverlay.kt` | 按字幕条目缓存的双语 `Canvas + StaticLayout` 描边字幕位图渲染器 |
| `engine/media/VideoExporter.kt` | Media3 `Transformer` 硬件 H.264/AAC 硬字幕压制，导出完成后自动写入系统相册 `Movies/SubForge/` |
| `data/repository/ModelManager.kt` | 自动检测设备 RAM 分档、支持 `hf-mirror.com` 断点续传下载与本地 `.gguf` SAF 导入 |

## 4. 荣耀 Magic6 Pro (16GB + 1TB) 最佳离线模型搭配

| 场景 | 必装 VAD | 推荐 ASR | 推荐本地翻译 GGUF |
| :--- | :--- | :--- | :--- |
| **多语种顶配（英/日/韩/欧 ⇄ 中）** | Silero VAD v5 (2MB) | Whisper Large-v3-Turbo INT8 (1.03GB) | **腾讯 HY-MT1.5-7B Q4_K_M (4.5GB)** |
| **日语影视 / ACG / 大尺度口语专精** | Silero VAD v5 (2MB) | SenseVoiceSmall INT8 (239MB) 或 Whisper Turbo | **SakuraLLM 7B v1.0 IQ4_XS (4.3GB)** |
| **超长视频极速处理（低发热）** | Silero VAD v5 (2MB) | SenseVoiceSmall INT8 (239MB) | **HY-MT1.5-1.8B Q4_K_M (1.1GB)** 或 **Sakura 1.5B (1.0GB)** |
| **欧美粗口/俚语/小众无审查模型** | Silero VAD v5 (2MB) | Whisper Large-v3-Turbo INT8 | 在「模型中心」直接导入任意去审查 `Qwen / Gemma / Llama` `.gguf` |
