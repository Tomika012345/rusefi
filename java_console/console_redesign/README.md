# rusEFI redesigned window (add-on)

`rusefi_redesign.jar` adds a redesigned main window to a stock `rusefi_console.jar`. The stock console
is not changed: it still connects, loads the INI and tune, and burns. The new window uses that same
connection and tune.

## Install

Copy these files into the console folder, next to `rusefi_console.jar`:

- `rusefi_redesign.jar`
- `rusEFI_redesign.bat` on Windows, or `rusefi_redesign.sh` on Linux and macOS

The window is flat and dark: a sans-serif font for labels, a monospaced one for numbers, and colour
only where it means something. Blue marks the current page and gauge values, green things that are on,
amber warnings and red alarms. F1–F8 switch pages.

A navigation tree runs down the left: the window's pages, then every gauge the INI defines, by
category, with a search box. Clicking a page opens it; clicking a gauge puts it on the Dashboard.

Start the console with the launcher. It opens the usual start-up window: choose a port and connect.
Once the console connects, the new window opens. The classic console stays open behind it, and it has
a **New UI** tab that reopens the new window if you close it.

If `ve_autotune_overlay.jar` is in the same folder, the VE Autotune+ tab loads too.

To go back to the stock console, start it the usual way, without the launcher.

## Pages

| Page | State |
|---|---|
| Dashboard | Done: a 6 × 4 grid of classic gauges, status, live values and ECU messages |
| Tuning | Placeholder; use the classic console for now |
| Log viewer, Knock analyzer, Lua scripting, Engine sniffer, Messages, Device | Placeholder; use the classic console for now |

Each placeholder page has a button that brings the classic console to the front. **Window → Classic
console** does the same.

## Where the Dashboard's data comes from

- **Gauges.** Classic black dials with a metal bezel, white ticks and numbers, an orange needle and a
  digital readout. Units, ranges and warning zones come from the INI's gauge definitions; amber and red
  bands mark the warning and danger zones, and the readout turns amber or red in them. Gauges whose
  INI limits are out of order (many repeat min/max) show no zones. Timing gauges with a ±100° INI
  range show −10…50°.
- **Choosing gauges.** Click a slot to select it, then click a gauge in the tree: it goes into that
  slot and the next slot is selected, so you can fill the dashboard gauge after gauge. With no slot
  selected, a gauge goes into the first empty slot. Right-click a slot to remove its gauge or reset
  the dashboard to the defaults. The layout is remembered between runs.
- **Status.** These are the INI's front-page indicators. Tune values come from the current tune and
  live values from the ECU. An indicator that is on shows green, information blue, a warning amber
  and an error red. Indicators with an empty label are hidden.
- **Values.** The main output channels with their units, in amber or red in a warning or danger zone.
