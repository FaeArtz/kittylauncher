#!/bin/bash
# Tests app/src/main/assets/guest/kitty-claude in an empty home folder. Needs node and jq.
K=$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets/guest/kitty-claude; H=$(mktemp -d); trap 'rm -rf "$H"' EXIT; bad=0
export HOME=$H; unset XDG_STATE_HOME
ok() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1"; echo "  want: $3"; echo "  got:  $2"; bad=1; fi; }
S=$H/.local/state/kittylauncher; k(){ bash $K "$@"; }
ok "ohne claude" "$(k on)" "start claude code once first"
mkdir $H/.claude; ok "ohne einstellungen an" "$(k on)" connected; k off >/dev/null; ok "wieder leer" "$(jq -c . $H/.claude/settings.json)" "{}"
cat > $H/.claude/settings.json <<'J'
{
  "model": "opus",
  "statusLine": { "type": "command", "command": "read -r x; echo \"meins ${#x}\"", "padding": 2 },
  "hooks": { "Stop": [ { "hooks": [ { "type": "command", "command": "echo hallo" } ] } ] }
}
J
A=$(jq -S -c . $H/.claude/settings.json); k on >/dev/null; k on >/dev/null
ok "zweimal an, einmal drin" "$(jq '[.hooks[][].hooks[]|select(.command|startswith("kitty-claude"))]|length' $H/.claude/settings.json)" 7
ok "eigener hook bleibt" "$(jq -r '.hooks.Stop[0].hooks[0].command' $H/.claude/settings.json)" "echo hallo"
J='{"session_id":"a-1","cwd":"/home/x/web","rate_limits":{"five_hour":{"used_percentage":42.5,"resets_at":1798394400},"seven_day":{"used_percentage":7,"resets_at":1798999999}}}'
ok "eigene zeile laeuft" "$(printf '%s\n' "$J" | k line)" "meins ${#J}"
ok "limits" "$(jq -c . $S/claude-limits.json)" '{"five_hour":{"used_percentage":42.5,"resets_at":1798394400},"seven_day":{"used_percentage":7,"resets_at":1798999999}}'
printf '{"session_id":"a-1"}' | k line >/dev/null; ok "ohne limits bleibt alt" "$(jq .five_hour.used_percentage $S/claude-limits.json)" 42.5
printf '%s' "$J" | k hook work; printf '{"session_id":"b-2","cwd":"/home/x/moon roll"}' | k hook wait
ok "zwei agents" "$(jq -c 'map([.name,.state])' $S/claude-agents.json)" '[["web","work"],["moon roll","wait"]]'
printf '{"session_id":"a-1","cwd":"/a\\"b"}' | k hook done; ok "anfuehrung im pfad" "$(jq -c 'map([.name,.state])' $S/claude-agents.json)" '[["~","done"],["moon roll","wait"]]'
printf '{"session_id":"../../x","cwd":"/a"}' | k hook done; ok "keine fremden pfade" "$(ls $S/claude-agents | wc -l)" 2
printf '%s' "$J" | k hook end; ok "ende" "$(jq length $S/claude-agents.json)" 1
for i in 1 2 3 4 5 6 7 8; do printf '{"session_id":"p%s","cwd":"/p%s"}' $i $i | k hook work & done; wait; ok "gleichzeitig, gueltig" "$(jq -e 'length>=1' $S/claude-agents.json)" true
ok "aus" "$(k off)" disconnected; ok "alles wie vorher" "$(jq -S -c . $H/.claude/settings.json)" "$A"; ok "aufgeraeumt" "$(ls $S | wc -l)" 0
echo '{ // x' > $H/.claude/settings.json; ok "kaputt bleibt" "$(k on)" "~/.claude/settings.json is not valid json, nothing changed"; ok "unveraendert" "$(cat $H/.claude/settings.json)" '{ // x'
exit $bad
