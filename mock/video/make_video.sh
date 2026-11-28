#!/bin/sh
# Re-render lumenplay-demo.mp4 from the stick captures in captures/ (no stick needed).
# Needs: python3 (numpy, Pillow), ffmpeg, Google Chrome. Intermediates go to a temp dir.
#   ./make_video.sh            full 1920x1080 render (~2 min)
#   ./make_video.sh --preview  960x540 quick check
#   MUSIC=/path/to/track.wav ./make_video.sh   use your own track instead of music.py
set -e
cd "$(dirname "$0")"
WORK="${WORK:-$(mktemp -d -t lumenplay-video)}"
echo "work dir: $WORK"
./render_assets.sh "$WORK/assets"
if [ -n "$MUSIC" ]; then
  [ -f "$MUSIC" ] || { echo "MUSIC file not found: $MUSIC" >&2; exit 1; }
  TRACK="$MUSIC"
else
  TRACK="$WORK/music.wav"
  python3 music.py "$TRACK"
fi
OUT=lumenplay-demo.mp4
[ "$1" = "--preview" ] && OUT="$WORK/lumenplay-demo-preview.mp4"
python3 compose.py captures "$WORK/assets" "$TRACK" "$OUT" "$@"
echo "-> $OUT"
