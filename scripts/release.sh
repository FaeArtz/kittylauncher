#!/usr/bin/env bash
# Baut eine Veröffentlichung nach dist/: signierte APK, Quellen von proot & Co. (GPL/LGPL), Prüfsummen.
# Lädt nichts hoch; der Befehl dafür steht am Ende.
#   scripts/release.sh            Veröffentlichung
#   scripts/release.sh foss       dazu die Fassung für F-Droid (kittylauncher_foss-…). Der Name muss hinter dem normalen
#                                 stehen: die beta.2 installiert einfach die erste APK der Liste
#   scripts/release.sh umzug      dazu eine APK für Geräte mit dem Debug-Schlüssel dieses PCs: gleicher Inhalt,
#                                 trägt den Wechsel auf den festen Schlüssel in sich, Daten bleiben
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
source scripts/env.sh
[ -f keystore.properties ] || { echo "keystore.properties fehlt (storeFile, storePassword, keyAlias)" >&2; exit 1; }
# Liegt nicht in git; ohne ihn fehlt der Schalter für den Grafikchip in der veröffentlichten App
[ -f app/src/main/assets/gpu/version ] || { echo "Grafiktreiber fehlt: erst scripts/build-turnip.sh" >&2; exit 1; }
VERSION="$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' app/build.gradle.kts)"
DIST="$ROOT/dist"
APK="$DIST/kittylauncher-$VERSION.apk"
FOSS=()
if [ "${1:-}" = foss ]; then
  ./gradlew clean assembleRelease -Pfoss
  mkdir -p "$DIST"
  FOSS=("$DIST/kittylauncher_foss-$VERSION.apk")
  cp app/build/outputs/apk/release/app-release.apk "${FOSS[0]}"
fi
# clean: nur ein frischer Bau ergibt überall dieselbe Datei
./gradlew clean assembleRelease
mkdir -p "$DIST"
cp app/build/outputs/apk/release/app-release.apk "$APK"
BT="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
"$BT/apksigner" verify --print-certs "$APK" | head -2

if [ "${1:-}" = umzug ]; then
  prop() { sed -n "s/^$1=//p" keystore.properties; }
  export KITTY_PW="$(prop storePassword)"
  old=(--ks "$HOME/.android/debug.keystore" --ks-key-alias androiddebugkey --ks-pass pass:android)
  new=(--ks "$(prop storeFile)" --ks-key-alias "$(prop keyAlias)" --ks-pass env:KITTY_PW)
  L="$(mktemp -d)/lineage"
  "$BT/apksigner" rotate --out "$L" --old-signer "${old[@]}" --new-signer "${new[@]}"
  "$BT/apksigner" sign --lineage "$L" --rotation-min-sdk-version 28 --out "$DIST/umzug-$VERSION.apk" \
    "${old[@]}" --next-signer "${new[@]}" "$APK"
  "$BT/apksigner" verify "$DIST/umzug-$VERSION.apk" && echo "umzug: $DIST/umzug-$VERSION.apk (nicht veröffentlichen)"
fi

# Quellen genau der Versionen, die in der APK stecken
SRC="$DIST/third-party-sources-$VERSION.tar.gz"
if [ ! -f "$SRC" ]; then
  W="$(mktemp -d)"; trap 'rm -rf "$W"' EXIT
  v() { sed -n "s/^$1=\([^ ]*\).*/\1/p" scripts/fetch-proot.sh; }
  curl -fsSL -o "$W/talloc-$(v TALLOC).tar.gz" "https://www.samba.org/ftp/talloc/talloc-$(v TALLOC).tar.gz"
  curl -fsSL -o "$W/libandroid-shmem-$(v SHMEM).tar.gz" "https://github.com/termux/libandroid-shmem/archive/refs/tags/v$(v SHMEM).tar.gz"
  curl -fsSL -o "$W/proot-$(v PROOT).zip" "https://github.com/termux/proot/archive/v$(v PROOT).zip"
  cp -r patches/proot "$W/patches-proot"; cp scripts/fetch-proot.sh "$W/"
  tar -czf "$SRC" -C "$W" .
fi
(cd "$DIST" && sha256sum "kittylauncher-$VERSION.apk" "${FOSS[@]##*/}" "third-party-sources-$VERSION.tar.gz" | tee "SHA256SUMS-$VERSION")
echo
echo "veröffentlichen: gh release create v$VERSION --prerelease --title 'kittylauncher $VERSION' --notes-file <datei> --target $(git rev-parse HEAD) $APK ${FOSS[*]} $SRC $DIST/SHA256SUMS-$VERSION"
[ -z "$(git status --porcelain)" ] || echo "ACHTUNG: es gibt nicht committete Änderungen, die APK passt zu keinem Commit"
