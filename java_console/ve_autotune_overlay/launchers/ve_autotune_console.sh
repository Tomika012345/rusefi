#!/usr/bin/env bash
# [tag:ve_autotune_overlay] Starts the stock rusEFI console with the VE Autotune+ tab.
# Keep this file, ve_autotune_overlay.jar and rusefi_console.jar in the same folder.
cd "$(dirname "$0")"
exec java -jar ve_autotune_overlay.jar "$@"
