# SubForge 字幕工坊（Android 全离线视频字幕与翻译）

基于 **Kotlin + Jetpack Compose + AndroidX Media3 + sherpa-onnx + llama.cpp** 打造的安卓端**全离线**视频加字幕与本地大模型翻译应用。

- **100% 本地离线**：音轨提取、VAD 人声切分、语音识别、大模型上下文翻译、硬字幕压制全部在手机本地执行，无联网上传、无 API 费用、无云端内容审查。
- **大尺度/口语/多语种精准翻译**：内置 **腾讯 HY-MT1.5（1.8B / 7B）** 与 **SakuraLLM（1.5B / 7B）** 专用模板及「忠实直译（无审查）」提示词，同时支持从手机本地存储**一键导入任意 `.gguf` 模型**。
- **轻量 Media3 硬件压制**：零 FFmpeg 依赖，兼容 **Android 15/16 16KB 内存页对齐**（适配荣耀 Magic6 Pro / MagicOS 10 等新系统），导出硬字幕 MP4 自动存入系统相册 `Movies/SubForge/`。

---

## 一、免装 Android Studio：GitHub Actions 一键云端编译 APK

本仓库已内置完整的自动化工作流 [`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml)：

1. 在 GitHub 上新建一个仓库（私有/公开均可），将当前工程推送上去：
   ```bash
   git init
   git add .
   git commit -m "Initial SubForge Android app"
   git branch -M main
   git remote add origin https://github.com/<你的用户名>/<仓库名>.git
   git push -u origin main
   ```
2. 打开 GitHub 仓库的 **Actions** 页面，等待 **Build SubForge Android APK** 运行完成（自动拉取 `sherpa-onnx` AAR 与 `llama.cpp` 源码、跑单测并交叉编译 `arm64-v8a` APK，约 6–10 分钟）。
3. 在构建详情页底部的 **Artifacts** 下载 `SubForge-Android-APKs`，解压得到 `SubForge-arm64-release.apk`，传到手机直接安装即可。

---

## 二、本地使用 Android Studio 编译（可选）

如果你本机已安装 Android Studio（JDK 17 + NDK r27 + CMake 3.22.1）：

1. 先运行依赖拉取脚本下载 `sherpa-onnx` 预编译 AAR 并克隆 `llama.cpp`：
   - **Windows PowerShell**（国内建议加 `$env:USE_HF_MIRROR="1"`）：
     ```powershell
     $env:USE_HF_MIRROR="1"
     .\scripts\fetch-deps.ps1
     ```
   - **macOS / Linux**：
     ```bash
     chmod +x scripts/fetch-deps.sh && ./scripts/fetch-deps.sh
     ```
2. 用 Android Studio 打开本项目目录，Sync 后直接 Run 到真机即可。

---

## 三、手机端首次使用步骤

1. 打开 **模型中心**，保持「启用 HuggingFace 国内镜像 (`hf-mirror.com`)」开启，依次下载：
   - **Silero VAD v5**（约 2MB，必装，用于切分人声与消除静音幻觉）
   - 语音识别模型：**SenseVoiceSmall (239MB)** 或 **Whisper Large-v3-Turbo (1.03GB)**
   - 本地翻译模型：16GB 旗舰机强推 **HY-MT1.5-7B (4.5GB)** 或日译中神器 **SakuraLLM 7B (4.3GB)**；也可点「从手机存储导入任意本地 `.gguf` 翻译模型」
2. 回到 **项目** 页，点击右下角 **+** 导入视频（或进入工作台后点右上角导入已有 `.srt`/`.vtt`）。
3. 选择原声与目标语言，点击 **一键双语**，等待全离线识别与翻译完成。
4. 点击字幕列表随时跳转核对、微调时间轴或单句重译，通过右上角调色板定制双语字号/颜色/描边，最后点击导出 **硬字幕 MP4** 或 **软字幕 `.srt`**。

更多架构细节与调优建议见 [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)。
