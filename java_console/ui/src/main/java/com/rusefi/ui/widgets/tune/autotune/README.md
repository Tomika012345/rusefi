# VE autotune

The console's **VE Autotune** tab corrects the VE table from the wideband and the target lambda table while you
drive. It is aimed at tuning VE from scratch and works from any INI with a `[VeAnalyze]` map.

Learned values go to ECU RAM through Tuning's working tune, so Tuning's write mode, undo and autosave apply.
Nothing is burned to flash unless you press **Burn to flash…**.

## Tabs

* **Live & Autotune**: Start / Pause, status (● LEARNING, ● DELAY TEST or why learning is off), what the grid shows
  (VE, target λ/AFR, lambda delay in ms), VE or tuning-status colours, the Table ▾ menu (reload, backup, backups
  folder, test write, table info), Revert VE and Burn to flash…. Below that: preset, `Tune: VE | Lambda delay | Both`,
  Undo last, Undo last minute and Smooth selection…; a row of gauges (click one to change it); a 12 s lambda chart
  shaded by the reason learning was off; the VE grid; a side panel with coverage, Autofill…, cell counts, risks,
  hints, stats and Lock / Unlock / Lock tuned.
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

By default the delay is `a + b / (RPM × load)` plus a first-order sensor lag (a = 30 ms, b = 7400, lag 80 ms).
With `Tune: Lambda delay` or `Both`, test cells (frames on the grid: red none, yellow some, green enough) get short
enrich steps (+8 % on the 3×3 cells around the point, under a second) and optionally lean steps. Fuel cuts are timed
passively. Both edges are fitted as first order plus dead time from the 25 % / 75 % crossings. **Build** fills the
table: bold cells are measured, italic cells come from the fit. You can smooth and edit it, then **Accept** it. The
step's VE change is always undone. Measured times include the RAM write latency of the connection.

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
