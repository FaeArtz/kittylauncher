#!/usr/bin/env bash
# Baut Mesas Vulkan-Treiber für Adreno (Turnip) mit Androids Kernel-Schnittstelle kgsl, für das Arch im Gast
# (aarch64, glibc). Archs eigenes Paket kann nur msm, das gibt es auf Android nicht. Zusammen mit Zink aus Archs
# mesa läuft damit auch OpenGL auf dem Grafikchip. Ergebnis: app/src/main/assets/gpu.
# Braucht: clang, lld, meson, ninja, bison, flex, python-mako, glslangValidator, wayland-scanner, bsdtar.
# Header und Bibliotheken zum Linken kommen aus den aktuellen Paketen von Arch Linux ARM.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION=26.3.3
SHA256=36d5dd6f96244ceb3ab27e93cd20da63c8c57800151d032955d4d7adc81df025
MIRROR="${ALARM_MIRROR:-http://mirror.archlinuxarm.org/aarch64}"
OUT="$ROOT/app/src/main/assets/gpu"
WORK="${KITTY_TURNIP_WORK:-$(mktemp -d)}"
[ -n "${KITTY_TURNIP_WORK:-}" ] || trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/pkg" "$WORK/sysroot"

if [ ! -f "$WORK/mesa.tar.xz" ]; then curl -fsSL -o "$WORK/mesa.tar.xz" "https://archive.mesa3d.org/mesa-$VERSION.tar.xz"; fi
echo "$SHA256  $WORK/mesa.tar.xz" | sha256sum -c --status || { echo "mesa: SHA256 passt nicht" >&2; exit 1; }

# Paket holen, Prüfsumme aus der Paketdatenbank vergleichen, in den Sysroot entpacken
fetch() { # <repo> <paket>
  local desc="" d file sum
  for d in "$WORK/$1/$2"-[0-9]*/desc; do
    [ -f "$d" ] && [ "$(sed -n '/%NAME%/{n;p}' "$d")" = "$2" ] && desc="$d"
  done
  [ -n "$desc" ] || { echo "$2 fehlt in $1" >&2; exit 1; }
  file="$(sed -n '/%FILENAME%/{n;p}' "$desc")"; sum="$(sed -n '/%SHA256SUM%/{n;p}' "$desc")"
  [ -f "$WORK/pkg/$file" ] || curl -fsSL -o "$WORK/pkg/$file" "$MIRROR/$1/${file//:/%3A}"
  echo "$sum  $WORK/pkg/$file" | sha256sum -c --status || { echo "$file: SHA256 passt nicht" >&2; exit 1; }
  bsdtar xf "$WORK/pkg/$file" -C "$WORK/sysroot"
}
for repo in core extra; do
  mkdir -p "$WORK/$repo"; curl -fsSL "$MIRROR/$repo/$repo.db.tar.gz" | bsdtar xf - -C "$WORK/$repo"
done
for p in glibc linux-api-headers gcc gcc-libs libgcc libstdc++ zlib zstd expat libffi; do fetch core "$p"; done
for p in libdrm wayland wayland-protocols; do fetch extra "$p"; done

rm -rf "$WORK/mesa-$VERSION" "$WORK/build"
bsdtar xf "$WORK/mesa.tar.xz" -C "$WORK"
for p in "$ROOT"/patches/mesa/*.patch; do patch -s -d "$WORK/mesa-$VERSION" -p1 < "$p"; done

FLAGS="'--target=aarch64-linux-gnu', '--sysroot=$WORK/sysroot', '--gcc-toolchain=$WORK/sysroot/usr'"
cat > "$WORK/cross" <<CROSS
[binaries]
c = ['clang', $FLAGS]
cpp = ['clang++', $FLAGS]
c_ld = 'lld'
cpp_ld = 'lld'
ar = 'llvm-ar'
strip = 'llvm-strip'
pkg-config = 'pkg-config'

[properties]
sys_root = '$WORK/sysroot'
pkg_config_libdir = '$WORK/sysroot/usr/lib/pkgconfig:/usr/share/pkgconfig'

[host_machine]
system = 'linux'
cpu_family = 'aarch64'
cpu = 'armv8-a'
endian = 'little'
CROSS

# Pfade des PCs nicht in die Datei, sonst ist jeder Bau anders
MAP="-ffile-prefix-map=$WORK=."
meson setup "$WORK/build" "$WORK/mesa-$VERSION" --cross-file "$WORK/cross" --prefix=/usr --libdir=lib --buildtype=release --wrap-mode=nodownload \
  -Dc_args="$MAP" -Dcpp_args="$MAP" -Db_ndebug=true -Dstrip=true \
  -Dplatforms=wayland -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl -Dgallium-drivers= -Dopengl=false -Dglx=disabled \
  -Degl=disabled -Dgbm=disabled -Dgles1=disabled -Dgles2=disabled -Dllvm=disabled -Dvideo-codecs= \
  -Dlibunwind=disabled -Dvalgrind=disabled -Dspirv-tools=disabled >"$WORK/log" 2>&1 || { tail -30 "$WORK/log" >&2; exit 1; }
DESTDIR="$WORK/dest" nice ninja -C "$WORK/build" -j "${JOBS:-$(nproc)}" install >>"$WORK/log" 2>&1 || { grep -E 'error|FAILED' "$WORK/log" | head -30 >&2; exit 1; }

mkdir -p "$OUT"
cp "$WORK/dest/usr/lib/libvulkan_freedreno.so" "$OUT/"
# Prüfprogramm für die Einstellungen, mit den Vulkan-Headern aus derselben Mesa
clang --target=aarch64-linux-gnu --sysroot="$WORK/sysroot" --gcc-toolchain="$WORK/sysroot/usr" -fuse-ld=lld -O2 -s -Wall \
  -I "$WORK/mesa-$VERSION/include" -o "$OUT/kitty-gpu-check" "$ROOT/native/gpu/check.c"
# Ändert sich mit jeder Datei, daran erkennt die App, dass sie im Gast erneuern muss
echo "mesa $VERSION kgsl $(cat "$OUT/libvulkan_freedreno.so" "$OUT/kitty-gpu-check" | sha256sum | cut -c1-12)" > "$OUT/version"
ls -la "$OUT"
llvm-readelf -d "$OUT/libvulkan_freedreno.so" | grep NEEDED
