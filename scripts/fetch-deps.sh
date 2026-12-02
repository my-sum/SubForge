#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIBS_DIR="$ROOT_DIR/app/libs"
LLAMA_DIR="$ROOT_DIR/third_party/llama.cpp"

mkdir -p "$LIBS_DIR" "$ROOT_DIR/third_party"

SHERPA_AAR="$LIBS_DIR/sherpa-onnx-static-link-onnxruntime-1.12.28.aar"
if [ ! -f "$SHERPA_AAR" ] || [ "$(stat -c%s "$SHERPA_AAR" 2>/dev/null || stat -f%z "$SHERPA_AAR")" -lt 1000000 ]; then
  echo "Downloading prebuilt sherpa-onnx Android AAR (1.12.28)..."
  rm -f "$LIBS_DIR"/sherpa-onnx*.aar
  if ! curl -fSL --retry 3 --retry-delay 5 \
    -o "$SHERPA_AAR" \
    "https://huggingface.co/csukuangfj2/sherpa-onnx-libs/resolve/main/android/aar/1.12.28/sherpa-onnx-static-link-onnxruntime-1.12.28.aar"; then
    echo "Fallback to sherpa-onnx 1.12.8 AAR..."
    SHERPA_AAR="$LIBS_DIR/sherpa-onnx-static-link-onnxruntime-1.12.8.aar"
    curl -fSL --retry 3 --retry-delay 5 \
      -o "$SHERPA_AAR" \
      "https://huggingface.co/csukuangfj/sherpa-onnx-libs/resolve/main/android/aar/1.12.8/sherpa-onnx-static-link-onnxruntime-1.12.8.aar"
  fi
fi

if [ ! -f "$LLAMA_DIR/CMakeLists.txt" ]; then
  echo "Cloning llama.cpp (shallow) into third_party/llama.cpp..."
  rm -rf "$LLAMA_DIR"
  git clone --depth 1 https://github.com/ggml-org/llama.cpp.git "$LLAMA_DIR"
fi

echo "Native dependencies ready:"
ls -lh "$LIBS_DIR"/*.aar
git -C "$LLAMA_DIR" log -1 --oneline
