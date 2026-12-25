# VE autotune

The **VE Autotune** page of the Tuning tab corrects the VE table from the wideband and the target lambda table
while you drive. It is aimed at tuning VE from scratch and works from any INI with a `[VeAnalyze]` map. The menu
lists the page right after the page that shows the tuned VE table, and it opens in the plot area like any other
page. Learning pauses while another page or tab shows and continues when you come back.

The VE and target tables are Tuning's own table editor: select one or many cells, type, use + − × ÷ =, the wheel,
Interpolate and Smooth exactly as on the VE page; hand edits are undone with Tuning's undo, and the autotuner takes
them over as its new values. Right-click cells to lock or unlock them (the autotuner never changes a locked cell,
you still can), set their authority or allowed area, or revert them. Locked
cells have a blue frame with a padlock (a corner tab in narrow cells), drifting cells an orange frame, delay test
cells a dashed frame; a cell's tooltip shows its statistics. The simulator's table and the lambda delay table,
which Tuning has no editor for, show in the autotuner's own grid.

Learned values go to ECU RAM through Tuning's working tune, so Tuning's write mode, undo and autosave apply.
Nothing is burned to flash unless you press **Burn to flash…**.

## Tabs

* **Live & Autotune**: Start / Pause, status (● LEARNING, ● DELAY TEST or why learning is off), what the grid shows
  (VE, target λ/AFR, lambda delay in ms), VE or tuning-status colours, the Table ▾ menu (reload, backup, backups
  folder, test write, table info), Revert VE and Burn to flash…. Below that: preset, `Tune: VE | Lambda delay | Both`,
  Undo last, Undo last minute and Smooth selection…; a 12 s lambda chart shaded by the reason learning was off,
  with the autotuner's tiles beside it (λ vs target, VE error, status, tuned cells; click one to change it); the
  table; a side panel with coverage, Autofill…, cell counts, risks, hints, stats and Lock / Unlock / Lock tuned.
  RPM, load and TPS show on Tuning's gauge strip and as the table's live dot.
* **Mapping**: which output channel plays which role. Saved per firmware signature.
* **Filters**: hold-off per condition, thresholds, custom filters such as `clt > 60` (require or block, with a
  hold time) and the INI's own VeAnalyze filters.
* **Tuning settings**: crediting, correction, averaging, strength, authority (step, total, direction, idle and
  high-load regions), smoothing while learning (with a kernel preview), tuned / auto-lock / drift, lean alarm,
  lambda delay and autofill margins. Presets: Safe first drive (default), Rough-in, Refine, Maintain, Custom.
* **Log**: what happened and every warning.

Without an ECU, the **Simulator** button runs a demo session on a simulated engine with a hidden "true" VE.

## How it learns

Each sample goes through the exclusion filter, is paired with the RPM/load from one lambda delay earlier and is
credited to the cells around that point. The correction factor is `measured λ / target λ × EGO`. A cell's stored
samples are rescaled whenever its VE changes, so they always describe the error that remains. A cell only counts
as tuned once samples from near its centre agree. Samples blended from further away partly measure the neighbouring
cells.

Safety: limits on the step size, the total change and the direction, and limits per region; locked cells never
change; auto-lock; drift watch (3 visits in a row more than 4 % off in the same direction); a lean alarm that forces
richer-only changes; undo / revert; sessions saved to `~/.rusEFI/autotune` and offered on reconnect.

## Lambda delay

By default the delay is `a + b / (RPM × load)` plus a first-order sensor lag (a = 30 ms, b = 7400, lag 80 ms):
the engine cycle and the sensor make up `a`, the exhaust's travel to the sensor `b / (RPM × load)`. At the same
rpm the load matters most at low rpm (100 ms and more near idle), little above about 3500 rpm.

With `Tune: Lambda delay` or `Both`, pressing Start first asks once per console session whether sudden mixture
changes are acceptable: each step can make the car bog, surge or jump. Saying no keeps tuning VE only. After that,
any point you hold steady is tested: once rpm and load stay within 0.4 of a cell for the steady time (twice as long
below 1500 rpm), the VE of the 3×3 cells around it goes up 8 % for under a second (optionally down at low load), and
both edges of the wideband's answer are fitted as first order plus dead time from the 25 % / 75 % crossings. A cell
is tested until it has enough results; fuel cuts are timed passively. Pausing, a filter or moving off the point
undoes a step at once. Measured times include the RAM write latency of the connection.

After each result the table is rebuilt: a fit of `a + b / (RPM × load)` to all results, plus each tested cell's
remaining error spread to cells up to about three cells away. Coverage counts tested cells, their neighbours and the
cells inside the outline of the tested points. Once it reaches 75 % (a tuning setting) the table is filled and used
at once; later results refill it. **Fill now** fills it earlier, **Smooth** evens out the untested cells, **Reset**
goes back to the formula and **Clear** deletes the results. In the delay view, bold cells are tested.

## Autofill

Estimates untuned cells from tuned ones. It fits an engine-shaped prior to the tuned cells, or uses the existing
table's shape for a base map or an earlier tune. Each estimated cell shows its own ± error, from a leave-one-out
check. The prompts and rich margins follow the handoff document. Tuned and locked cells are never changed.

## Code

`autotune/` holds the engine (no Swing in the core classes): `AutotuneSession`, `VeLearner`, `ExclusionFilter`,
`CustomFilter`, `LambdaDelay`, `DelayTester`, `Autofill`, `Coverage`, `ResidualHints`, `Roles`, `AutotuneSettings`,
`SessionStore`, `EngineSimulator`, plus the views (`VeGridView`, `LambdaChart`, `GaugeRow`, `SettingsTabs`,
`AutofillDialog`). The tab itself is `../VeAutotunePane.java`. Tests: `AutotuneCoreTest`, and
`VeAutotuneDemoScreenshot` renders the tabs with the simulator.
