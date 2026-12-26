#!/usr/bin/env bash
# Baut die Rust-Crates für arm64-v8a und legt die .so nach app/src/main/jniLibs.
# Aufruf: scripts/build-native.sh [debug|release]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
source "$ROOT/scripts/env.sh"
PROFILE="${1:-debug}"
FLAGS=()
[ "$PROFILE" = release ] && FLAGS+=(--release)
cd "$ROOT/native"
# libxkbcommon (statisch) für Smithay; einmal bauen, danach nur bei Änderung des Skripts
[ -f "$ROOT/native/third_party/android/lib/libxkbcommon.a" ] || "$ROOT/scripts/fetch-xkbcommon.sh"
# Pfade dieses PCs raus aus dem Programm: so entsteht überall dieselbe Datei (F-Droid vergleicht das)
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-L native=$ROOT/native/third_party/android/lib --remap-path-prefix=$ROOT=/kitty --remap-path-prefix=${CARGO_HOME:-$HOME/.cargo}=/cargo"
cargo ndk -t arm64-v8a -P 29 -o "$ROOT/app/src/main/jniLibs" build "${FLAGS[@]}"
