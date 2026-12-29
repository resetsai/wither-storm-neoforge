#!/usr/bin/env bash
# Record a headless 1280x720 H.264 MP4 video simultaneously with ShowcaseDirector PNG screenshots.
# Usage: tools/record_showcase.sh <director.txt> <output.mp4> <raw.log> [display_num]
set -euo pipefail

if [[ $# -lt 3 ]]; then
  echo "Usage: $0 <director.txt> <output.mp4> <raw.log> [display_num]" >&2
  exit 2
fi

RECIPE="$(realpath "$1")"
OUT_MP4="$(realpath -m "$2")"
RAW_LOG="$(realpath -m "$3")"
DISP="${4:-99}"
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"

mkdir -p "$(dirname "$OUT_MP4")" "$(dirname "$RAW_LOG")"
rm -rf "$REPO_ROOT/run/flex-showcase/saves" \
       "$REPO_ROOT/run/flex-showcase/screenshots" \
       "$REPO_ROOT/run/flex-showcase/director.txt" \
       "$OUT_MP4"
cp "$RECIPE" "$REPO_ROOT/run/flex-showcase/director.txt"

Xvfb ":$DISP" -screen 0 1280x720x24 -nolisten tcp >/tmp/xvfb-"$DISP".log 2>&1 &
XVFB_PID=$!
FF_PID=""
cleanup() {
  if [[ -n "$FF_PID" ]] && kill -0 "$FF_PID" 2>/dev/null; then
    kill -INT "$FF_PID" 2>/dev/null || true
    wait "$FF_PID" 2>/dev/null || true
  fi
  if kill -0 "$XVFB_PID" 2>/dev/null; then
    kill "$XVFB_PID" 2>/dev/null || true
    wait "$XVFB_PID" 2>/dev/null || true
  fi
}
trap cleanup EXIT

for _ in $(seq 1 30); do
  [[ -e "/tmp/.X11-unix/X$DISP" ]] && break
  sleep 0.1
done

ffmpeg -hide_banner -loglevel warning -y \
  -f x11grab -framerate 20 -video_size 1280x720 -i ":$DISP" \
  -c:v libx264 -preset veryfast -crf 24 -pix_fmt yuv420p -movflags +faststart \
  "$OUT_MP4" >/tmp/ffmpeg-"$DISP".log 2>&1 &
FF_PID=$!

DISPLAY=":$DISP" LP_NUM_THREADS=2 LIBGL_ALWAYS_SOFTWARE=1 ALSOFT_DRIVERS=null \
JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=2" \
  "$REPO_ROOT/gradlew" --offline --no-daemon --max-workers=2 \
  -Pflex -Pshowcase runClient -x downloadAssets >"$RAW_LOG" 2>&1
RC=$?

# Wait briefly so final frames flush into the MP4 container before SIGINT.
sleep 1
cleanup
trap - EXIT

echo "EXIT=$RC MP4=$OUT_MP4"
ls -lh "$OUT_MP4" 2>/dev/null || true
ls -lh "$REPO_ROOT/run/flex-showcase/screenshots/" 2>/dev/null || true
exit "$RC"
