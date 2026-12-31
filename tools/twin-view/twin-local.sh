#!/usr/bin/env bash
# Run only in a clean, disposable local copy. No download or saved world is needed.
set -eu
cd "$(dirname "$0")/../.."
if [[ -e /tmp/.X11-unix/X90 || -e /tmp/.X90-lock ]]; then echo "Display :90 in use"; exit 2; fi
if [[ -e run/flex-height ]]; then echo "Choose a fresh workspace for this demonstration"; exit 2; fi
: "${GRADLE_USER_HOME:?Offline cache required}"
: "${JAVA_HOME:?JDK 21 required}"
: "${XVFB:?Path to local Xvfb required}"
: "${ASSETS_FILE:?Path to the cached ModDev minecraft_assets.properties required}"
export DISPLAY=:90 LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=1
export ALSOFT_DRIVERS=null
export JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=2 -Dwitherstorm.twinProbe=true -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=9"
export PATH="$JAVA_HOME/bin:$PATH"
unset WAYLAND_DISPLAY
mkdir -p run/flex-height build/flex-lab-showcase-height/moddev
cp "$ASSETS_FILE" build/flex-lab-showcase-height/moddev/minecraft_assets.properties
cp tools/twin-view/twin.director run/flex-height/director.txt
cat >run/flex-height/options.txt <<'OPTIONS'
version:3955
renderDistance:7
simulationDistance:5
enableVsync:false
maxFps:36
renderClouds:"false"
gamma:0.65
soundCategory_master:0.0
bobView:false
tutorialStep:none
OPTIONS
"$XVFB" "$DISPLAY" -screen 0 1280x720x24 -nolisten tcp -noreset +extension GLX +render > twin-display.log 2>&1 &
display_pid=$!
trap 'kill "$display_pid" 2>/dev/null || true' EXIT
./gradlew --no-daemon --max-workers=2 -Pflex -PsableLab -Pshowcase -PheightProbe runClient -x downloadAssets --offline
