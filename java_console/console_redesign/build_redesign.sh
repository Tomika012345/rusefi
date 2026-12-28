#!/usr/bin/env bash
# [tag:console_redesign] Builds rusefi_redesign.jar: the redesigned main window as an add-on for a stock
# rusefi_console.jar. It compiles against the stock jar only, so the stock console stays untouched.
# Usage: build_redesign.sh <stock rusefi_console.jar> [output dir]
set -euo pipefail
STOCK_JAR=$(realpath "${1:?usage: build_redesign.sh <stock rusefi_console.jar> [output dir]}")
OUT_DIR=$(realpath -m "${2:-build}")
HERE=$(cd "$(dirname "$0")" && pwd)
WORK="$OUT_DIR/work"
rm -rf "$WORK"
mkdir -p "$WORK/classes"

javac -nowarn -encoding UTF-8 --release 8 -cp "$STOCK_JAR" -d "$WORK/classes" $(find "$HERE/src" -name '*.java') 2>&1 \
    | grep -v "^warning: \[options\]\|^Note:\|^1 warning" || true
test -f "$WORK/classes/com/rusefi/redesign/RedesignTabProvider.class"

cp -r "$HERE/resources/." "$WORK/classes/"
# the VE autotune add-on is picked up too when it sits next to the console
cat > "$WORK/MANIFEST.MF" <<MF
Manifest-Version: 1.0
Main-Class: com.rusefi.Launcher
Class-Path: rusefi_console.jar ve_autotune_overlay.jar
MF
mkdir -p "$OUT_DIR"
(cd "$WORK/classes" && jar cfm "$OUT_DIR/rusefi_redesign.jar" "$WORK/MANIFEST.MF" .)
echo "$OUT_DIR/rusefi_redesign.jar"
