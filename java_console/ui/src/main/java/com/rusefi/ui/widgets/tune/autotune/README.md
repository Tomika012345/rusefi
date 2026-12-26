# VE autotune

The **VE Autotune** page of the Tuning tab corrects the VE table from the wideband and the target lambda table
while you drive. It is aimed at tuning VE from scratch and works from any INI with a `[VeAnalyze]` map. The menu
lists the page right after the page that shows the tuned VE table, and it opens in the plot area like any other
page. Learning pauses while another page or tab shows and continues when you come back.

The VE and target tables are Tuning's own table editor: select one or many cells, type, use + − × ÷ =, the wheel,
Interpolate and Smooth exactly as on the VE page; hand edits are undone with Tuning's undo, and the autotuner takes
them over as its new values. Right-click cells to lock or unlock them (the autotuner never changes a locked cell,
you still can), set their authority or allowed area, or revert them. Each cell shows a tune-count pie on the
left (empty ring: no data, amber share: weighted hits so far, green: tuned; a padlock instead on locked
cells) and a change bar on the right (up: VE raised, down: lowered since the session start; square-root scale,
full height and a red cap at the cell's change limit), both only where they fit beside the value; the Progress and Change toggles hide them. Cells keep the editor's VE
colours. Pointing at a group in the cell counts (no data, learning, tuned, locked, drifting…) frames its cells
in the table. Locked cells
have a blue frame (a corner tab in narrow cells), drifting cells an orange frame; a cell's tooltip shows its
statistics.

Learned values go to ECU RAM through Tuning's working tune, so Tuning's write mode, undo and autosave apply.
Nothing is burned to flash unless you press **Burn to flash**.

## The page and its windows

* **The page**: two rows of equal buttons: Start / Pause, Progress and Change (show or hide the cell pie and bar), Table ▾ (reload,
  backup, backups folder, test write, table info), Revert VE, Burn to flash, Reset progress (after a
  yes, every cell's samples, weighted hits, confidence, status and auto-lock start again, and the driving-time
  share; VE values, manual locks and the delay table stay); Preset and the window
  buttons (Autofill, Filters, Tuning settings, Lambda delay, Log). The autotuner's status (● LEARNING, why learning is off, alarms) is framed text in the top-right
  corner. Below: a 12 s mixture chart as wide as the table (the "▾ Mixture graph" button above it hides or shows it; both show / hide states are remembered), with a translucent area per reason learning was off
  and, in its top-right corner, mixture vs target (λ or AFR as the tune's `useLambdaOnInterface` says) and the VE error; the VE table,
  whose toolbar adds Lock, Unlock and Lock tuned to the editor's own tools (Δ, interpolate, smooth, rebin); a
  right-hand column with "What stops learning" (only the reason holding learning back, large on a band in its colour: the blocking formulas by name for the filter list, "· hold-off" while one runs, other active conditions smaller below; "● Learning" when nothing does), then coverage (with a ▾ / ▸ show / hide button for its title; one summary line, the two main risks and a "+N more" button that lists every risk, "Show less" folds them,
  the groups that have cells) and hints when there are any. The
  target table is its own Tuning page.
* **Filters**: two parts.
  * *Conditions*, grouped Engine (cranking / after start, trigger error, fuel cut, overrun), Fuelling (accel
    enrichment, wall wetting, transient) and Sensors (wideband not ready: no lambda reading). Each row: a tick box
    (unticked: it never stops learning, shown as "off" on the page), its hold-off in seconds, and its own
    thresholds: cranking below N rpm; overrun when every ticked check holds (TPS ≤ %, RPM ≥; none ticked: never);
    transient when any ticked rate is above its limit (TPS %/s, MAP kPa/s, RPM rpm/s).
  * The *filter list* [tag:filter_list] of formulas: on/off, name, formula, mode ("Learn only when" or "Stop
    when"), its own hold time and a live value with Pass / Blocked. Formulas are terms `name op value` joined by
    `&&` (`<`, `>`, `<=`, `>=`, `=`, `!=`, `&` for flag bits); names are role aliases (rpm, map, tps, clt, iat,
    lambda, vss, gear…), or the INI's output channels (e.g. `AFRValue`; without an INI, `afr` is
    lambda × 14.7). The list starts with *RPM* (`rpm >= 400 && rpm <= 9000`) and *Mixture*
    (`lambda >= 0.6 && lambda <= 1.6`, rewritten on the INI's `AFRValue` as `AFRValue >= 8.8 && AFRValue <= 23.5`
    when the tune shows AFR; `AFRValue` uses the ECU's own stoichiometric ratio, the rewrite assumes 14.7), then the INI's VeAnalyze filters (their value is
    editable where the INI allows it; on/off, value and hold are kept by name and the rows rebuilt from the INI on
    open; its filters on the RPM and lambda channels are left out, the two formulas cover them), then your own.
    Formulas that read the wideband do not arm during a fuel cut, which reads lean by design and has its own
    wait (dead time + 3 × lag at that point, by time, so a far-off table cannot block it).
  A row that holds stops learning ("Not learning: filter Minimum CLT"); a row in its hold time acts like a hold-off,
  so a condition that is active now is reported first. Settings saved before the formulas get their RPM and mixture
  limits as the two formulas, and lose the old default `clt > 60` (the INI's Minimum CLT does that job).
* **Tuning settings**: crediting, correction, averaging, strength, authority (step, total, direction, idle and
  high-load regions), smoothing while learning (with a kernel preview), tuned / auto-lock / drift, lean alarm
  and autofill margins. Presets: Safe first drive (default), Rough-in, Refine, Maintain, Custom. Its second tab,
  Mapping, sets which output channel plays which role, saved per firmware signature.
* **Lambda delay**: the delay table, below.
* **Log**: what happened and every warning; the button shows unread warnings.

Each window opens next to the console and keeps its state when closed.

The page has no simulator button. For the tests and screenshots (`toggleSimulatorForTests`) a simulated engine
with a hidden "true" VE runs a session of its own (the open table's axes and VE, target λ 1.00) on Tuning's editor,
from a one-table INI kept in memory (`SimulatorVeTable`), with the blue cursor at the simulated rpm and load.

## How it learns

Each sample goes through the exclusion filter, is paired with the RPM/load from one lambda delay earlier and is
credited to the cells around that point. The correction factor is `measured λ / target λ × EGO`. A cell's stored
samples are rescaled whenever its VE changes, so they always describe the error that remains. A cell only counts
as tuned once samples from near its centre agree. Samples blended from further away partly measure the neighbouring
cells.

Two counts are kept per cell. Plain samples (credit² × steadiness) gate the corrections, which grow to full
strength over "Samples for full correction" (20), so a cell far off target still corrects quickly. Weighted hits
decide confidence, status, auto-lock and the pie: a sample within "Full hit up to error %" (3 %) of target counts
fully, the hit falls linearly to "Smallest hit" (0.1) at "Smallest hit from error %" (12 %), and a cell needs
"Hits for full confidence" (80) [tag:weighted_hits]. Smoothing protection goes by the plain samples. The cell
tooltip shows both counts.

Safety: limits on the step size, the total change and the direction, and limits per region; locked cells never
change; auto-lock; drift watch (3 visits in a row more than 4 % off in the same direction); a lean alarm that forces
richer-only changes; undo / revert; backups in `~/.rusEFI/autotune`.

Each session starts fresh from the open VE table: learned statistics are not carried over. The mapping, settings and
delay table are saved per firmware signature and table and load silently on the next session.

## Lambda delay

The learner pairs each lambda reading with the rpm and load from one delay earlier. Everything about that delay is
in the **Lambda delay** window: the table on the right (dead time in ms; bold = tested on the car, italic =
preview or filled; double-click to set cells), Smooth and Back to the generic formula below it, and three ways to
set it on the left:

* **Presets**: stock car with the sensor in the downpipe, close-coupled stock sensor, race car with the sensor at
  the collector joint or far down the exhaust, Harley / V-twin head pipe, motorcycle inline-4, turbo with the
  sensor in the downpipe, open exhaust turbo with a short dump pipe, single cylinder. Pipe sizes follow the tune's
  displacement and cylinder count; pick the wideband's link (analog, CAN, slow/filtered).
* **Calculator**: the same model from your answers: displacement, cylinders, which cylinders reach the sensor,
  header length and diameter, merge-to-sensor length and diameter, turbo and turbine volume, wideband link and
  exhaust temperatures. Dead time = sensor + 1.25 engine cycles + 0.7 × the exhaust's travel time at the flow set
  by rpm, load and exhaust temperature (`DelayModel`).
* **Tuner**: measures it on the car. Starting it asks once per console session whether sudden mixture changes are
  acceptable (each step can make the car bog, surge or jump). Then any point you hold steady is tested: once rpm
  and load stay within 0.4 of a cell for the steady time (twice as long below 1500 rpm), the VE of the 3×3 cells
  around it goes up 8 % for under a second (optionally down at low load), and both edges of the wideband's answer
  are fitted as first order plus dead time from the 25 % / 75 % crossings. Fuel cuts are timed passively. After
  each result the table is rebuilt from a fit of `a + b / (RPM × load)` plus each tested cell's remaining error
  spread to nearby cells; once tested cells, their neighbours and the cells between them cover 75 % (a setting) it
  is used at once. Fill now, Clear results and the step settings are on the same tab. The tuner runs whether VE
  learning runs or not, and stops when the page is left. Measured times include the RAM write latency.

Until a table is set, the generic formula `a + b / (RPM × load)` with lag applies (a = 30 ms, b = 7400, lag
80 ms). The table and where it came from carry over to the next session.

## Autofill

Estimates untuned cells from tuned ones. It fits an engine-shaped prior to the tuned cells, or uses the existing
table's shape for a base map or an earlier tune. Each estimated cell shows its own ± error, from a leave-one-out
check. The prompts and rich margins follow the handoff document. Tuned and locked cells are never changed.

"Update automatically every …" (30 s to 30 min, default 2 min; the interval is kept with the settings) re-runs
the accepted options on that interval and accepts the result. Switching it on takes Accept; switching it off or
changing the interval applies at once. Accept is always available: it previews first when needed, fills what it can,
and starts auto-update even when nothing can be filled yet (Autofill estimates from tuned cells only; the dialog
says so when there are none), so the updates fill cells by themselves once cells are tuned. While it runs the Autofill button turns green and counts down to the next
update ("Autofill ⟳ 1:57"; the tooltip has the interval and the last update). It stops when the session changes.

The lambda delay table (and the smoothing kernel preview) use the app's table colours from
`CalibrationColorPalette`, light or dark with the theme, with black or white text per cell, like Tuning's editor.

The page has a violet wand icon in the Tuning navigation (`icons/tuning/autotune48.png`, the Tabler Icons "wand",
MIT licence) and detaches into its own window with the page's detach button, like the INI's pages
(`CalibrationPanelWorkspace`, `[tag:ve_autotune_page]`). The window holds the one autotuner; meanwhile the Tuning
page shows a note with "Show the window". Closing the window brings the autotuner back to the page; an open window
is restored with the console's other detached pages.

## Front / rear cylinders

[tag:front_rear_cylinders] For a V-twin such as a Harley with a VE table per cylinder: when the tune has two cylinders
(`cylindersCount` 2) on two different fuel banks (`cylinderBankSelect1` / `cylinderBankSelect2`) and the INI offers an
active VE analysis map for each bank, both tables learn at the same time, each from its own wideband and closed-loop
correction. A map's bank is the trailing number of its lambda channel (`veAnalyzeAfrLambda2` is bank 2; none is
bank 1); each cylinder takes the map of the bank `cylinderBankSelect` puts it on. A table titled "Front" or "Rear" is
named so, otherwise "Cylinder N". The table box at the top right lists "Front · cylinder 1 · wideband 1" and the
other: it picks the table on screen (status, chart, filters and the table editor follow it); the other cylinder goes on
learning and writing in the background with its own progress. Start / Pause, settings and Reset progress apply to
both; delay tests, Revert, Autofill and locks act on the table on screen. Firmware with one shared VE table (like the
current rusEFI master, also with engine type Harley) stays in the usual one-table mode.

## Code

`autotune/` holds the engine (no Swing in the core classes): `AutotuneSession`, `VeLearner`, `ExclusionFilter`,
`CustomFilter`, `LambdaDelay`, `DelayTester`, `Autofill`, `Coverage`, `ResidualHints`, `Roles`, `AutotuneSettings`,
`SessionStore`, `EngineSimulator`, plus the views (`VeGridView`, `LambdaChart`, `SettingsTabs`,
`AutofillDialog`, `LambdaDelayWindow`, `DelayModel`). The page itself is `../VeAutotunePane.java`. Tests: `AutotuneCoreTest`, and
`VeAutotuneDemoScreenshot` renders the page and its windows with the simulator.
