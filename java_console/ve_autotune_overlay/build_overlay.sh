#!/usr/bin/env bash
# [tag:ve_autotune_overlay] Builds ve_autotune_overlay.jar: the VE autotuner as an add-on for a stock
# rusefi_console.jar. The overlay's autotune sources are generated from the console's own sources, so the fork and
# the overlay never drift apart:
#   VeAutotunePane   -> VeAutotuneOverlayPane  (the stock console has its own VeAutotunePane; never shadow it)
#   TuningTableView  -> AutotuneTableView      (this console's table editor with the autotuner's hooks)
#   CalibrationColorPalette (outside its package) -> AutotuneColorBridge
#   context.burnTune -> OverlayBurn.burn
# Usage: build_overlay.sh <stock rusefi_console.jar> [output dir]
set -euo pipefail
STOCK_JAR=$(realpath "${1:?usage: build_overlay.sh <stock rusefi_console.jar> [output dir]}")
OUT_DIR=$(realpath -m "${2:-build}")
HERE=$(cd "$(dirname "$0")" && pwd)
UI_SRC="$HERE/../ui/src/main/java/com/rusefi/ui/widgets/tune"
WORK="$OUT_DIR/work"
rm -rf "$WORK"
mkdir -p "$WORK/src/com/rusefi/ui/widgets/tune" "$WORK/classes"

GEN="$WORK/src/com/rusefi/ui/widgets/tune"
cp -r "$UI_SRC/autotune" "$GEN/"
rm -f "$GEN/autotune/README.md"
cp "$UI_SRC/VeAutotunePane.java" "$GEN/VeAutotuneOverlayPane.java"
cp "$UI_SRC/VeAutotuneCellMarks.java" "$UI_SRC/SimulatorVeTable.java" "$GEN/"
cp "$UI_SRC/TuningTableView.java" "$GEN/AutotuneTableView.java"
cp -r "$HERE/src/." "$WORK/src/"

find "$GEN" -name '*.java' -exec sed -i \
    -e 's/\bVeAutotunePane\b/VeAutotuneOverlayPane/g' \
    -e 's/\bTuningTableView\b/AutotuneTableView/g' \
    -e 's/com\.rusefi\.ui\.widgets\.tune\.CalibrationColorPalette\./com.rusefi.ui.widgets.tune.AutotuneColorBridge./g' \
    -e 's/context\.burnTune(/OverlayBurn.burn(context, /g' {} +

javac -nowarn -encoding UTF-8 --release 8 -cp "$STOCK_JAR" -d "$WORK/classes" $(find "$WORK/src" -name '*.java') 2>&1 \
    | grep -v "^warning: \[options\]\|^Note:\|^1 warning" || true
test -f "$WORK/classes/com/rusefi/ui/widgets/tune/VeAutotuneOverlayTab.class"

cp -r "$HERE/resources/." "$WORK/classes/"
cat > "$WORK/MANIFEST.MF" <<MF
Manifest-Version: 1.0
Main-Class: com.rusefi.Launcher
Class-Path: rusefi_console.jar
MF
mkdir -p "$OUT_DIR"
(cd "$WORK/classes" && jar cfm "$OUT_DIR/ve_autotune_overlay.jar" "$WORK/MANIFEST.MF" .)
echo "$OUT_DIR/ve_autotune_overlay.jar"
