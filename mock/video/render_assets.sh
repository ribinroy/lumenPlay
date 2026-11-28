#!/bin/sh
# Render the video's text layers and logo frames with headless Chrome (transparent PNGs).
# Usage: ./render_assets.sh OUT_DIR
set -e
cd "$(dirname "$0")"
OUT="${1:?out dir}"
mkdir -p "$OUT/text" "$OUT/logo"
CHROME="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
shot() { # shot URL OUT W H
  "$CHROME" --headless=new --disable-gpu --hide-scrollbars --window-size="$3,$4" \
    --default-background-color=00000000 --virtual-time-budget=1200 \
    --screenshot="$2" "$1" >/dev/null 2>&1
}
# every text layer id defined in scenes/text.html (text.html?list prints them)
IDS=$("$CHROME" --headless=new --disable-gpu --dump-dom "file://$PWD/scenes/text.html?list" 2>/dev/null |
  python3 -c 'import re,sys; print(re.search(r"<pre id=\"ids\">(.*?)</pre>", sys.stdin.read(), re.S).group(1))')
[ -n "$IDS" ] || { echo "could not list text ids" >&2; exit 1; }
for id in $IDS; do
  shot "file://$PWD/scenes/text.html?id=$id" "$OUT/text/$id.png" 1920 1080 &
  # a few in parallel
  [ $(jobs -p | wc -l) -ge 6 ] && wait
done
wait
# logo: 1.35 s at 30 fps (41 frames)
i=0
while [ $i -le 40 ]; do
  t=$(python3 -c "print(round($i/30, 4))")
  shot "file://$PWD/scenes/logo.html?t=$t" "$OUT/logo/$(printf %02d $i).png" 900 900 &
  [ $(jobs -p | wc -l) -ge 6 ] && wait
  i=$((i+1))
done
wait
echo "assets -> $OUT"
