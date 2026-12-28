# VE autotune overlay

`ve_autotune_overlay.jar` adds the VE autotuner to a stock rusEFI console as an extra tab, **VE Autotune+**, without
changing `rusefi_console.jar`. Started on its own, `rusefi_console.jar` (or `rusefi_updater.exe`) is the plain stock
console; started through the overlay it is the same console with the extra tab.

## Install and start

1. Copy `ve_autotune_overlay.jar` and a launcher into the folder that holds `rusefi_console.jar` (the bundle's
   `console` folder). Do not rename `rusefi_console.jar`: the overlay's manifest names it as its classpath.
2. Start the console with `VE_Autotune_console.bat` (Windows), `ve_autotune_console.sh` (Linux, macOS) or
   `java -jar ve_autotune_overlay.jar`. The bundle's own JRE (`..\jre`) is used when it is there.
3. Connect as usual. The VE Autotune+ tab sits among the console's tabs.

## What differs from the full console build

The tab has the full autotuner: learning, filters and the filter list, lambda delay (presets, calculator, tuner),
Autofill with auto-update, coverage and hints, cell glyphs and menus, front / rear cylinders, Reset progress. It lives
in its own console tab instead of the Tuning tab's navigation, so there is no menu page, nav icon or detach button.
The VE table editor in the tab is the autotuner's copy of Tuning's editor. Hand edits there and learned values go to
Tuning's working tune (`UIContext.applyTuneEdit`), so Tuning's pages, undo, write mode and autosave see them. Burn to
flash in the tab asks Tuning to burn when the console offers it; the stock console does not, so the tab points to the
Tuning tab's Burn button. The stock console keeps its own, simpler VE Autotune tab.

## How it works

[tag:ve_autotune_overlay] The stock console discovers `com.rusefi.ui.plugins.ConsoleTabProvider` implementations
through `META-INF/services` on its classpath and adds a tab for each; a failing provider is logged and never stops the
console. The overlay jar's manifest has `Main-Class: com.rusefi.Launcher` (the stock entry point) and
`Class-Path: rusefi_console.jar`, so `java -jar ve_autotune_overlay.jar` runs the stock console with the overlay on its
classpath.

`build_overlay.sh <stock rusefi_console.jar> [output dir]` generates the overlay sources from this console's own
sources (`ui/src/main/java/com/rusefi/ui/widgets/tune`) and compiles them against the given stock jar only:

| In the console | In the overlay | Why |
|---|---|---|
| `VeAutotunePane` | `VeAutotuneOverlayPane` | The stock console has its own `VeAutotunePane`; the overlay never shadows a stock class. |
| `TuningTableView` | `AutotuneTableView` | Tuning's editor with the autotuner's hooks (cell decorator, cell menu, toolbar buttons, live point, in-place refresh). |
| `CalibrationColorPalette` outside its package | `AutotuneColorBridge` | The stock palette is package-private. |
| `context.burnTune(…)` | `OverlayBurn.burn(context, …)` | Uses `UIContext.burnTune` when present, else points to Tuning's Burn. |

`src/` holds the overlay's own classes: the tab provider and host (`VeAutotuneOverlayTab`), the colour bridge and
the burn fallback. The host builds the VE table editor for the autotuner's table, follows Tuning's working tune in
place and sends hand edits back through `applyTuneEdit`.

An overlay is built against one stock console. A later stock console with the same public classes keeps working; if
a class it uses changed, the tab fails to load (logged) while the console itself starts as usual, and the overlay
needs rebuilding against that console.
