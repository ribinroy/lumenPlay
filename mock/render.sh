#!/bin/sh
# Render mock HTML screens to 1920x1080 PNGs with headless Chrome.
# Usage: ./render.sh [name ...]   (default: all screens)
cd "$(dirname "$0")"
CHROME="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
[ $# -eq 0 ] && set -- home details player settings settings-connected settings-home onboarding onboarding-code onboarding-success
for n in "$@"; do
  page="$n.html"
  case "$n" in
    settings-connected) page="settings.html?connected";;
    onboarding-success) page="onboarding-code.html?success";;
  esac
  "$CHROME" --headless=new --disable-gpu --hide-scrollbars --window-size=1920,1080 \
    --virtual-time-budget=1500 --screenshot="$PWD/$n.png" "file://$PWD/$page" >/dev/null 2>&1
  echo "rendered $n.png"
done
