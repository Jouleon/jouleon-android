#!/usr/bin/env bash
# Verification gate for jouleon-android: Rust fmt/clippy/test, Android native build, Gradle tests + APK.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
step() { printf '\n==> %s\n' "$*"; }

step "cargo fmt --check"
(cd "$ROOT/rust/jouleon-android-core" && cargo fmt --all --check)

step "cargo clippy --all-targets -D warnings"
(cd "$ROOT/rust/jouleon-android-core" && cargo clippy --all-targets -- -D warnings)

step "cargo test & host JNI library build"
(cd "$ROOT/rust/jouleon-android-core" && cargo test && cargo build)

step "build Android native .so libraries"
bash "$ROOT/scripts/build-rust.sh"

step "gradle testDebugUnitTest assembleDebug"
(cd "$ROOT" && ./gradlew testDebugUnitTest assembleDebug --no-daemon)

echo
echo "check passed"
