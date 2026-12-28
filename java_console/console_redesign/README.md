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

The tuning navigation runs down the left: the INI's menus (Setup, Fuel, Ignition, Cranking, Idle and so
on) with their groups and pages, and a search box. Clicking a page opens it on the Tuning page. Pages
the current settings do not use are dim; pages the INI hides for this tune are left out.

Start the console with the launcher. It opens the usual start-up window: choose a port and connect.
Once the console connects, the new window opens. The classic console stays open behind it, and it has
a **New UI** tab that reopens the new window if you close it.

If `ve_autotune_overlay.jar` is in the same folder, the VE Autotune+ tab loads too.

To go back to the stock console, start it the usual way, without the launcher.

## Pages

| Page | State |
|---|---|
| Dashboard | Done: a 6 × 4 grid of classic gauges, status, live values and ECU messages |
| Tuning | Done: the page picked in the tree, in the stock settings editor |
| Log viewer, Knock analyzer, Lua scripting, Engine sniffer, Messages, Device | Placeholder; use the classic console for now |

Each placeholder page has a button that brings the classic console to the front. **Window → Classic
console** does the same.

## Tuning

A page opens in the console's own settings editor, with its fields, tables and curves. Each edit goes
into the classic console's working tune, the same way the classic Tuning tab's edits do, so writing to
the ECU, undo, autosave and unburned-change marks work as there. Only the values the page changed are
copied, so changes made elsewhere in the meantime are kept.

**Undo**, **Redo**, **Write** and **Burn** at the top right are the classic Tuning tab's own buttons:
they run its handlers and are enabled exactly when its buttons are. The classic tab builds its toolbar
on first use, which the first edit also does; until then they are disabled.

## Where the Dashboard's data comes from

- **Gauges.** Classic black dials with a metal bezel, white ticks and numbers, an orange needle and a
  digital readout. Units, ranges and warning zones come from the INI's gauge definitions; amber and red
  bands mark the warning and danger zones, and the readout turns amber or red in them. Gauges whose
  INI limits are out of order (many repeat min/max) show no zones. Timing gauges with a ±100° INI
  range show −10…50°.
- **Choosing gauges.** Click an empty slot, or double-click a gauge, to choose a gauge from every gauge
  the INI defines, grouped by category, with a search box. Right-click a slot to choose, remove its
  gauge or reset the dashboard to the defaults. The layout is remembered between runs.
- **Status.** These are the INI's front-page indicators. Tune values come from the current tune and
  live values from the ECU. An indicator that is on shows green, information blue, a warning amber
  and an error red. Indicators with an empty label are hidden.
- **Values.** The main output channels with their units, in amber or red in a warning or danger zone.
