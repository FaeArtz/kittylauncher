#!/bin/bash
# Testet app/src/main/assets/guest/kitty-mirrors mit einem falschen curl, ohne Netz.
set -eu
here=$(cd "$(dirname "$0")/.." && pwd)
script=$here/app/src/main/assets/guest/kitty-mirrors
t=$(mktemp -d)
trap 'rm -rf "$t"' EXIT
mkdir -p "$t/bin"
# Fake: Host aus der URL; "alt" hat einen Stand von gestern, "tot" antwortet nicht, Zeit = Reihenfolge
cat > "$t/bin/curl" <<'FAKE'
#!/bin/bash
url=${@: -1}
h=${url#http://}; h=${h%%.mirror*}
if [ -n "${KITTY_ALL_DEAD:-}" ] || [ "$h" = tot ]; then printf '\nKITTY 000 6.0\n'; exit 28; fi
case "$h" in
  schnell) echo "Last-Modified: Fri, 25 Dec 2026 19:39:55 GMT"; printf '\nKITTY 200 0.05\n' ;;
  langsam) echo "Last-Modified: Fri, 25 Dec 2026 19:39:55 GMT"; printf '\nKITTY 200 0.90\n' ;;
  alt)     echo "Last-Modified: Thu, 24 Dec 2026 10:00:00 GMT"; printf '\nKITTY 200 0.01\n' ;;
  *)       echo "Last-Modified: Fri, 25 Dec 2026 19:39:55 GMT"; printf '\nKITTY 200 0.50\n' ;;
esac
FAKE
chmod +x "$t/bin/curl"
cat > "$t/mirrorlist" <<'LIST'
Server = http://mirror.archlinuxarm.org/$arch/$repo
# Server = http://schnell.mirror.archlinuxarm.org/$arch/$repo
# Server = http://langsam.mirror.archlinuxarm.org/$arch/$repo
# Server = http://alt.mirror.archlinuxarm.org/$arch/$repo
# Server = http://tot.mirror.archlinuxarm.org/$arch/$repo
LIST
cp "$t/mirrorlist" "$t/orig"
run() { PATH="$t/bin:$PATH" KITTY_MIRRORLIST="$t/mirrorlist" KITTY_MIRROR_MARKER="$t/marker" bash "$script" "$@"; }
fail() { echo "FEHLER: $*"; exit 1; }

# Alle tot: Liste bleibt, kein Marker, --once blockiert die Shell nicht
KITTY_ALL_DEAD=1 run --once >/dev/null 2>&1 || fail "--once ohne Netz muss 0 liefern"
cmp -s "$t/mirrorlist" "$t/orig" || fail "Liste ohne Netz verändert"
[ ! -e "$t/marker" ] || fail "Marker ohne Erfolg gesetzt"
if KITTY_ALL_DEAD=1 run >/dev/null 2>&1; then fail "ohne Netz muss Exit 1 kommen"; fi

# Normal: alt und tot raus, schnell vor langsam, Geo-IP zuletzt
out=$(run)
servers=$(grep '^Server' "$t/mirrorlist" | sed -E 's#.*http://([^/]+)/.*#\1#' | tr '\n' ' ')
first=$(echo "$servers" | awk '{print $1}')
[ "$first" = schnell.mirror.archlinuxarm.org ] || fail "schnellster nicht zuerst: $servers"
echo "$servers" | grep -q 'alt\.' && fail "veralteter Mirror drin: $servers"
echo "$servers" | grep -q 'tot\.' && fail "toter Mirror drin: $servers"
[ "$(echo "$servers" | awk '{print $NF}')" = mirror.archlinuxarm.org ] || fail "Geo-IP nicht als Rückfall am Ende: $servers"
echo "$out" | grep -q '^alt .* outdated$' || fail "veraltet nicht angezeigt: $out"
cmp -s "$t/mirrorlist.kitty-orig" "$t/orig" || fail "Original nicht gesichert"
[ -e "$t/marker" ] || fail "Marker fehlt"

# --once danach: still, nichts geändert
before=$(cat "$t/mirrorlist")
[ -z "$(run --once)" ] || fail "--once nach Erfolg nicht still"
[ "$before" = "$(cat "$t/mirrorlist")" ] || fail "--once hat neu geschrieben"

# --dry ändert nichts
rm "$t/marker"; cp "$t/orig" "$t/mirrorlist"
run --dry >/dev/null
cmp -s "$t/mirrorlist" "$t/orig" || fail "--dry hat geschrieben"
echo "kitty-mirrors: alle Tests grün"
