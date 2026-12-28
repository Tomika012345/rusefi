# rusEFI redesigned window (add-on)

`rusefi_redesign.jar` adds a redesigned main window to a stock `rusefi_console.jar`. The stock console
is not changed: it still connects, loads the INI and tune, and burns. The new window uses that same
connection and tune.

## Install

Copy these files into the console folder, next to `rusefi_console.jar`:

- `rusefi_redesign.jar`
- `rusEFI_redesign.bat` on Windows, or `rusefi_redesign.sh` on Linux and macOS

Start the console with the launcher. It opens the usual start-up window: choose a port and connect.
Once the console connects, the new window opens. The classic console stays open behind it, and it has
a **New UI** tab that reopens the new window if you close it.

If `ve_autotune_overlay.jar` is in the same folder, the VE Autotune+ tab loads too.

To go back to the stock console, start it the usual way, without the launcher.

## Pages

| Page | State |
|---|---|
| Dashboard | Done: eight round gauges, a 15 s graph log, status chips, live values and ECU messages |
| Tuning | Placeholder; use the classic console for now |
| Log viewer, Knock analyzer, Lua scripting, Engine sniffer, Messages, Device | Placeholder; use the classic console for now |

Each placeholder page has a button that brings the classic console to the front. **Window → Classic
console** does the same.

## Where the Dashboard's data comes from

- **Gauges.** Gauge titles, units, ranges and warning zones come from the INI's gauge definitions. The
  ignition gauge shows −10…50° when the INI's range is wider than 100°.
- **Status chips.** These are the INI's front-page indicators. Tune values come from the current tune and
  live values from the ECU. Each chip's colour follows the INI: green is on, yellow a warning, red an
  error, blue information. Indicators with an empty label are hidden.
- **Graph log and values.** Both show the ECU's output channels, sampled 40 times a second. The pause
  button freezes the graph log.

## Build

```
./build_redesign.sh <stock rusefi_console.jar> [output dir]
```

The build compiles against the stock jar only, for Java 8 and later.
