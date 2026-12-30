#!/usr/bin/env bash
# Cross-compiles rust/jouleon-android-core into app/src/main/jniLibs/<abi>/libjouleon_android_core.so.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
RUST_DIR="$ROOT/rust/jouleon-android-core"
JNILIBS="$ROOT/app/src/main/jniLibs"

NDK="${ANDROID_NDK:-${ANDROID_NDK_HOME:-}}"
if [[ -z "$NDK" && -n "${ANDROID_HOME:-}" ]]; then
  NDK="$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -1 || true)"
fi
if [[ -z "$NDK" ]]; then
  echo "Android NDK not found. Set ANDROID_NDK or install via sdkmanager." >&2
  exit 1
fi

HOST_TAG="linux-x86_64"
if [[ "$(uname -s)" == "Darwin" ]]; then
  HOST_TAG="darwin-x86_64"
fi
LLVM_BIN="$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin"
API_LEVEL=26

build_target() {
  local target="$1"
  local abi="$2"
  local linker="$3"

  echo "==> Building jouleon-android-core for $target ($abi)"
  mkdir -p "$JNILIBS/$abi"
  (
    cd "$RUST_DIR"
    CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$LLVM_BIN/aarch64-linux-android${API_LEVEL}-clang" \
    CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$LLVM_BIN/x86_64-linux-android${API_LEVEL}-clang" \
    AR_aarch64_linux_android="$LLVM_BIN/llvm-ar" \
    AR_x86_64_linux_android="$LLVM_BIN/llvm-ar" \
    CC_aarch64_linux_android="$LLVM_BIN/aarch64-linux-android${API_LEVEL}-clang" \
    CC_x86_64_linux_android="$LLVM_BIN/x86_64-linux-android${API_LEVEL}-clang" \
    cargo build --release --target "$target"
  )
  cp "$RUST_DIR/target/$target/release/libjouleon_android_core.so" "$JNILIBS/$abi/libjouleon_android_core.so"
  ls -lh "$JNILIBS/$abi/libjouleon_android_core.so"
}

TARGETS="${1:-all}"
if [[ "$TARGETS" == "all" || "$TARGETS" == "arm64" ]]; then
  build_target "aarch64-linux-android" "arm64-v8a" "aarch64-linux-android${API_LEVEL}-clang"
fi
if [[ "$TARGETS" == "all" || "$TARGETS" == "x86_64" ]]; then
  build_target "x86_64-linux-android" "x86_64" "x86_64-linux-android${API_LEVEL}-clang"
fi

echo "Native libraries ready in $JNILIBS"
