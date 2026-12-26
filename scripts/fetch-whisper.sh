#!/usr/bin/env bash
# Baut native/speech mit whisper.cpp (MIT) nach app/src/main/jniLibs/arm64-v8a, zweimal: libkitty_speech.so läuft
# auf jedem arm64, libkitty_speech_v82.so nutzt dotprod + fp16 (ab ca. 2018, deutlich schneller). Welche passt,
# entscheidet voice/WhisperLib.kt.
#   scripts/fetch-whisper.sh         für die App
#   scripts/fetch-whisper.sh cli     Prüfprogramm für diesen PC nach native/target/speech-cli
# Braucht: NDK und CMake aus dem Android SDK (scripts/env.sh), ninja.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
source "$ROOT/scripts/env.sh"
VERSION=1.9.6
SHA256=7ab15dc88022d2425ad94dcffd8abbf1b6d7018089b4e48d6b40780738e0b445
OUT="$ROOT/app/src/main/jniLibs/arm64-v8a"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

curl -fsSL -o "$WORK/src.tar.gz" "https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v$VERSION.tar.gz"
echo "$SHA256  $WORK/src.tar.gz" | sha256sum -c --status || { echo "whisper.cpp: SHA256 mismatch" >&2; exit 1; }
tar xzf "$WORK/src.tar.gz" -C "$WORK"

CMAKE="$(ls -d "$ANDROID_HOME"/cmake/*/bin/cmake 2>/dev/null | sort -V | tail -1 || true)"
CMAKE="${CMAKE:-cmake}"
common=(-S "$ROOT/native/speech" -G Ninja -DCMAKE_BUILD_TYPE=Release -DWHISPER_SRC="$WORK/whisper.cpp-$VERSION"
  -DBUILD_SHARED_LIBS=OFF -DGGML_OPENMP=OFF -DWHISPER_BUILD_TESTS=OFF -DWHISPER_BUILD_EXAMPLES=OFF)
run() { "$@" >>"$WORK/log" 2>&1 || { tail -40 "$WORK/log" >&2; exit 1; }; }

if [ "${1:-}" = cli ]; then
  run "$CMAKE" "${common[@]}" -B "$WORK/cli" -DKITTY_CLI=ON
  run "$CMAKE" --build "$WORK/cli" --target speech-cli
  mkdir -p "$ROOT/native/target"; cp "$WORK/cli/speech-cli" "$ROOT/native/target/"
  exit
fi

android() { # name, arch
  run "$CMAKE" "${common[@]}" -B "$WORK/$1" -DKITTY_LIB="$1" -DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH="$2" \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 \
    -DCMAKE_C_FLAGS="-ffunction-sections -fdata-sections -ffile-prefix-map=$WORK=." -DCMAKE_CXX_FLAGS="-ffunction-sections -fdata-sections -ffile-prefix-map=$WORK=."
  run "$CMAKE" --build "$WORK/$1" --target "$1"
}
android kitty_speech armv8-a
android kitty_speech_v82 armv8.2-a+dotprod+fp16
mkdir -p "$OUT"
for l in kitty_speech kitty_speech_v82; do
  "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-strip -o "$OUT/lib$l.so" "$WORK/$l/lib$l.so"
done
ls -la "$OUT"/libkitty_speech*
