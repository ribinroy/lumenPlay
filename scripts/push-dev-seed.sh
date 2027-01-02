#!/usr/bin/env bash
# Pushes the Plex test server from the untracked dev.properties (PLEX_URL, PLEX_TOKEN) to a
# device running a DEBUG build of LumenPlay. The debug-only DevSeed (data/src/debug) reads the
# file on the next launch, deletes it, and configures that server if no Plex server is set up
# yet. Nothing is compiled into the APK; release builds ignore the file.
#
#   scripts/push-dev-seed.sh [adb-serial]
#
# The file goes to the app's own external files dir, which adb can write and the app reads
# without permissions (other apps can't reach it on Android 11+). Never commit dev.properties.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PROPS="$ROOT/dev.properties"
PKG=com.ribin.lumenplay
DIR=/sdcard/Android/data/$PKG/files
ADB=("${ADB:-adb}")
[ $# -ge 1 ] && ADB+=(-s "$1")

[ -f "$PROPS" ] || { echo "no dev.properties at $PROPS" >&2; exit 1; }
prop() { sed -n "s/^[[:space:]]*$1[[:space:]]*[=:][[:space:]]*//p" "$PROPS" | tail -n 1 | tr -d '\r'; }
URL="$(prop PLEX_URL)"
TOKEN="$(prop PLEX_TOKEN)"
[ -n "$URL" ] && [ -n "$TOKEN" ] || { echo "dev.properties needs PLEX_URL and PLEX_TOKEN" >&2; exit 1; }
json_escape() { printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'; }

TMP="$(mktemp)"
trap 'rm -f "$TMP"' EXIT
chmod 600 "$TMP"
printf '{"plexUrl":"%s","plexToken":"%s"}\n' "$(json_escape "$URL")" "$(json_escape "$TOKEN")" > "$TMP"

"${ADB[@]}" shell mkdir -p "$DIR"
"${ADB[@]}" push "$TMP" "$DIR/lumenplay-dev.json" >/dev/null
echo "pushed the dev seed to $DIR (read and deleted on the next launch of a debug build;"
echo "restart the app: adb shell am force-stop $PKG)"
