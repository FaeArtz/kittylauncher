#!/usr/bin/env bash
# Baut libxkbcommon statisch für arm64 Android nach native/third_party/android (für Smithays Tastatur).
# Datenordner fest einkompiliert: der Compositor legt dort beim Start die eigenen Mini-Regeln ab
# (native/crates/kitty-compositor/xkb). So muss niemand im laufenden JVM-Prozess setenv aufrufen.
# Braucht: NDK (scripts/env.sh), meson, ninja, bison, bsdtar.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
source "$ROOT/scripts/env.sh"
VERSION=1.13.3
SHA256=b50339154ec5351fe985cfa874cd3367e1e656b2688a1f23f3ed856fbb94d6f2
OUT="$ROOT/native/third_party/android"
# Muss zu XKB_ROOT in kitty-compositor/src/keymap.rs passen.
XKB_ROOT=/data/data/art.faeartz.kittylauncher/files/xkb
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

curl -fsSL -o "$WORK/src.tar.gz" "https://github.com/xkbcommon/libxkbcommon/archive/refs/tags/xkbcommon-$VERSION.tar.gz"
echo "$SHA256  $WORK/src.tar.gz" | sha256sum -c --status || { echo "libxkbcommon: SHA256 passt nicht" >&2; exit 1; }
(cd "$WORK" && bsdtar xf src.tar.gz)

TC="$(echo "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin)"
cat > "$WORK/android.cross" <<CROSS
[binaries]
c = '$TC/aarch64-linux-android29-clang'
ar = '$TC/llvm-ar'
strip = '$TC/llvm-strip'
pkg-config = 'false'

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
CROSS

meson setup "$WORK/build" "$WORK/libxkbcommon-xkbcommon-$VERSION" --cross-file "$WORK/android.cross" \
  --prefix=/usr --libdir=lib --default-library=static --buildtype=release \
  -Denable-tools=false -Denable-x11=false -Denable-wayland=false -Denable-docs=false \
  -Denable-xkbregistry=false -Denable-bash-completion=false \
  -Dxkb-config-root="$XKB_ROOT" -Dx-locale-root="$XKB_ROOT/locale" >"$WORK/log" 2>&1 \
  || { tail -30 "$WORK/log" >&2; exit 1; }
DESTDIR="$WORK/dest" ninja -C "$WORK/build" install >>"$WORK/log" 2>&1 || { tail -30 "$WORK/log" >&2; exit 1; }
# Der Pfad steckt in der Bibliothek, darum neutral bauen und erst hier an den Platz legen
mkdir -p "$OUT"; cp -r "$WORK/dest/usr/lib" "$WORK/dest/usr/include" "$OUT/"
# Woraus es gebaut ist, damit build-native.sh weiß, ob es neu muss.
echo "$VERSION $SHA256 $XKB_ROOT" > "$OUT/.source"
ls -la "$OUT/lib/libxkbcommon.a"
