#!/bin/bash
# Double-click to build My IONIQ 5 for this Mac. When everything passes it puts the app in
# Applications and opens it. Logs and pictures of the widgets go in the "results" folder.
cd "$(dirname "$0")" || exit 1
export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"
WORK="$HOME/Library/Caches/MyIoniq5Build"   # outside any synced folder, which breaks signing
RESULTS="$PWD/results"
APP="My IONIQ 5.app"

build() {
  mkdir -p "$RESULTS" && rm -f "$RESULTS"/*.txt "$RESULTS"/*.png
  echo running > "$RESULTS/status.txt"
  { sw_vers; xcodebuild -version; } > "$RESULTS/versions.txt" 2>&1 || {
    cat "$RESULTS/versions.txt"; echo "Open Xcode once, accept its license and let it finish installing, then try again."; return 1; }
  if ! xcodebuild -checkFirstLaunchStatus > /dev/null 2>&1; then
    echo "xcode-first-launch" >> "$RESULTS/versions.txt"
    echo "Xcode hasn't finished setting itself up. Open Xcode once, then try again."; return 1
  fi

  # Build both even if the first fails, so one run shows every error.
  local ok=0
  echo "Building the app..."
  xcodebuild -project MyIoniq5.xcodeproj -scheme MyIoniq5 -configuration Release -derivedDataPath "$WORK" build > "$RESULTS/app-build.txt" 2>&1 || ok=1
  echo "Building and running the checks..."
  if xcodebuild -project MyIoniq5.xcodeproj -scheme Check -configuration Debug -derivedDataPath "$WORK" build > "$RESULTS/check-build.txt" 2>&1; then
    CAR_PNG=Resources/car.png "$WORK/Build/Products/Debug/Check" "$RESULTS" > "$RESULTS/checks.txt" 2>&1 || ok=1
  else ok=1; fi
  if [ $ok != 0 ]; then grep -hE "error:|^FAIL" "$RESULTS"/*.txt | sort -u | head -20; return 1; fi

  local built="$WORK/Build/Products/Release/$APP"
  { codesign --verify --deep --strict --verbose=2 "$built" && codesign -d --entitlements - "$built/Contents/PlugIns/MyIoniq5Widget.appex" \
    && ls "$built/Contents/PlugIns/MyIoniq5Widget.appex/Contents/Resources"; } > "$RESULTS/verify.txt" 2>&1 || { cat "$RESULTS/verify.txt"; return 1; }
  pkill -x "My IONIQ 5"; sleep 1
  rm -rf "/Applications/$APP" && ditto "$built" "/Applications/$APP" && open "/Applications/$APP"
}

while true; do
  if build; then echo passed > "$RESULTS/status.txt"; printf '\nDone. My IONIQ 5 is in Applications and open. You can close this window.\n'; exit 0; fi
  echo failed > "$RESULTS/status.txt"
  printf '\nThat did not build. Tell Claude, wait for the fix, then press Return here to try again. '
  read -r || exit 1
done
