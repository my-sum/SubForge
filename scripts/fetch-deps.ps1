$ErrorActionPreference = "Stop"

$RootDir = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$LibsDir = Join-Path $RootDir "app\libs"
$ThirdPartyDir = Join-Path $RootDir "third_party"
$LlamaDir = Join-Path $ThirdPartyDir "llama.cpp"

New-Item -ItemType Directory -Force -Path $LibsDir | Out-Null
New-Item -ItemType Directory -Force -Path $ThirdPartyDir | Out-Null

$SherpaAar = Join-Path $LibsDir "sherpa-onnx-static-link-onnxruntime-1.12.28.aar"
$UseMirror = $env:USE_HF_MIRROR -eq "1"
$HfHost = if ($UseMirror) { "https://hf-mirror.com" } else { "https://huggingface.co" }

if (-not (Test-Path $SherpaAar) -or ((Get-Item $SherpaAar).Length -lt 1000000)) {
    Write-Host "Downloading sherpa-onnx Android AAR (1.12.28) from $HfHost ..."
    Get-ChildItem -Path $LibsDir -Filter "sherpa-onnx*.aar" -ErrorAction SilentlyContinue | Remove-Item -Force
    $PrimaryUrl = "$HfHost/csukuangfj2/sherpa-onnx-libs/resolve/main/android/aar/1.12.28/sherpa-onnx-static-link-onnxruntime-1.12.28.aar"
    try {
        Invoke-WebRequest -Uri $PrimaryUrl -OutFile $SherpaAar -UseBasicParsing
    } catch {
        Write-Host "Primary URL failed, trying fallback 1.12.8..."
        $SherpaAar = Join-Path $LibsDir "sherpa-onnx-static-link-onnxruntime-1.12.8.aar"
        $FallbackUrl = "$HfHost/csukuangfj/sherpa-onnx-libs/resolve/main/android/aar/1.12.8/sherpa-onnx-static-link-onnxruntime-1.12.8.aar"
        Invoke-WebRequest -Uri $FallbackUrl -OutFile $SherpaAar -UseBasicParsing
    }
}

if (-not (Test-Path (Join-Path $LlamaDir "CMakeLists.txt"))) {
    Write-Host "Cloning llama.cpp into third_party\llama.cpp..."
    git clone --depth 1 https://github.com/ggml-org/llama.cpp.git $LlamaDir
}

Write-Host "All native dependencies are ready!"
Get-Item (Join-Path $LibsDir "sherpa-onnx*.aar") | Format-Table Name, Length
