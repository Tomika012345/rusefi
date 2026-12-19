package com.rusefi.ui.widgets.tune.autotune;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * Measures how late the wideband sees a fuel change, on chosen test cells of the VE grid.
 * <p>
 * Enrich step: VE of the 3×3 cells around the operating point is raised for under a second.
 * Lean step: VE lowered, only at low load and with lambda near target. Fuel cut: passive, times
 * the ECU's own DFCO. Both edges of a step are timed from interpolated 25 % / 75 % crossings and
 * fitted as first order plus dead time. The temporary VE change is always undone, also on abort.
 */
public final class DelayTester {
    public enum StepType {ENRICH, LEAN, FUEL_CUT}

    public enum CellState {NOT_TESTED, SOME, ENOUGH}

    private enum Phase {IDLE, STEADY, ON, OFF}

    static final double STEP_ON_SECONDS = 0.7;
    static final double STEP_OFF_SECONDS = 1.0;

    public static final class Measurement {
        public final double deadTime;
        public final double lag;
        public final StepType type;

        Measurement(double deadTime, double lag, StepType type) {
            this.deadTime = deadTime;
            this.lag = lag;
            this.type = type;
        }
    }

    private final int rows;
    private final int cols;
    private final double[] rpmAxis;
    private final double[] loadAxis;
    private final boolean[][] testCell;
    private final List<List<Measurement>> results = new ArrayList<>();
    private final Deque<double[]> lambdaTrace = new ArrayDeque<>();
    private double[][] multiplier;
    private Phase phase = Phase.IDLE;
    private StepType stepType;
    private int stepRow;
    private int stepCol;
    private double phaseStart;
    private double steadyStart = Double.NaN;
    private double stepOn;
    private double stepOff;
    private boolean onApplied;
    private boolean offApplied;
    private double baseline;
    private double expected;
    private int rejected;
    private int lastTested = -1;
    // passive fuel cut
    private double cutStart = Double.NaN;
    private double cutBaseline;
    private int cutRow;
    private int cutCol;
    private String status = "Idle";

    public DelayTester(double[] rpmAxis, double[] loadAxis, int cellCount) {
        this.rpmAxis = rpmAxis;
        this.loadAxis = loadAxis;
        rows = loadAxis.length;
        cols = rpmAxis.length;
        testCell = new boolean[rows][cols];
        multiplier = Grids.filled(rows, cols, 1);
        for (int i = 0; i < rows * cols; i++) {
            results.add(new ArrayList<>());
        }
        chooseCells(cellCount);
    }

    /** Spreads about {@code count} test cells over the drivable area, leaving out the full-load row. */
    public void chooseCells(int count) {
        for (boolean[] row : testCell) {
            java.util.Arrays.fill(row, false);
        }
        int usableRows = Math.max(1, rows - 1);
        int perRow = Math.max(1, (int) Math.round(Math.sqrt(count * (double) cols / usableRows)));
        int rowCount = Math.max(1, Math.min(usableRows, (int) Math.ceil(count / (double) perRow)));
        for (int i = 0; i < rowCount; i++) {
            int r = (int) Math.round((i + 0.5) * usableRows / rowCount - 0.5);
            for (int j = 0; j < perRow; j++) {
                int c = (int) Math.round((j + 0.5) * cols / perRow - 0.5);
                testCell[Math.max(0, Math.min(rows - 2 < 0 ? 0 : rows - 2, r))][Math.max(0, Math.min(cols - 1, c))] = true;
            }
        }
    }

    public void toggle(int r, int c) {
        testCell[r][c] = !testCell[r][c];
    }

    public boolean isTestCell(int r, int c) {
        return testCell[r][c];
    }

    public List<Measurement> results(int r, int c) {
        return Collections.unmodifiableList(results.get(r * cols + c));
    }

    public CellState state(int r, int c, int needed) {
        int n = results.get(r * cols + c).size();
        return n == 0 ? CellState.NOT_TESTED : n < needed ? CellState.SOME : CellState.ENOUGH;
    }

    public int rejectedCount() {
        return rejected;
    }

    public int measuredCount() {
        int n = 0;
        for (List<Measurement> l : results) {
            n += l.size();
        }
        return n;
    }

    public String status() {
        return status;
    }

    /** True from the start of a step until its falling edge has been recorded; VE learning pauses meanwhile. */
    public boolean isStepping() {
        return phase == Phase.ON || phase == Phase.OFF;
    }

    /** VE multiplier the writer applies on top of the learned value; 1 outside a step. */
    public double multiplier(int r, int c) {
        return multiplier[r][c];
    }

    public boolean hasOverride() {
        for (double[] row : multiplier) {
            for (double v : row) {
                if (v != 1) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The writer calls this right after the VE change of a step (or its removal) went out, with the
     * sample clock's time, so the edges are timed from when the fuel actually changed.
     */
    public void markApplied(double time) {
        if (phase == Phase.ON && !onApplied) {
            stepOn = time;
            onApplied = true;
        } else if (phase == Phase.OFF && !offApplied) {
            stepOff = time;
            offApplied = true;
        }
    }

    /** Undo any temporary VE change at once; returns true when something must be written. */
    public boolean abort() {
        boolean had = hasOverride();
        multiplier = Grids.filled(rows, cols, 1);
        if (phase != Phase.IDLE) {
            status = "Step aborted";
        }
        phase = Phase.IDLE;
        steadyStart = Double.NaN;
        return had;
    }

    /**
     * @param reason the exclusion filter's verdict for this sample (null = clean)
     * @return true when the VE override changed and must be written
     */
    boolean process(Sample s, ExclusionFilter.Reason reason, AutotuneSettings st) {
        double t = s.time;
        double lambda = s.lambda();
        if (Double.isFinite(lambda)) {
            lambdaTrace.addLast(new double[]{t, lambda});
            while (!lambdaTrace.isEmpty() && lambdaTrace.peekFirst()[0] < t - 4) {
                lambdaTrace.removeFirst();
            }
        }
        passiveFuelCut(s, reason, st);
        if (st.tuneMode == AutotuneSettings.TuneMode.VE) {
            return abort();
        }
        double rpm = s.rpm(), load = s.load();
        int r = (int) Math.round(Grids.position(loadAxis, load));
        int c = (int) Math.round(Grids.position(rpmAxis, rpm));
        switch (phase) {
            case IDLE:
            case STEADY: {
                boolean candidate = reason == null && Double.isFinite(rpm) && Double.isFinite(load)
                    && testCell[r][c] && state(r, c, st.testsPerCell) != CellState.ENOUGH && chooseType(s, st) != null;
                if (!candidate || (phase == Phase.STEADY && (r != stepRow || c != stepCol))) {
                    phase = Phase.IDLE;
                    steadyStart = Double.NaN;
                    status = candidate ? "Hold steady" : "Waiting for a test cell";
                    if (!candidate) {
                        return false;
                    }
                }
                if (phase == Phase.IDLE) {
                    phase = Phase.STEADY;
                    steadyStart = t;
                    stepRow = r;
                    stepCol = c;
                }
                if (t - steadyStart >= st.delaySteadySeconds && lambdaNoise(t, st.delaySteadySeconds) < 0.01) {
                    stepType = chooseType(s, st);
                    baseline = meanLambda(t - 0.3, t);
                    double pct = stepType == StepType.ENRICH ? st.stepEnrichPercent : -st.stepLeanPercent;
                    expected = baseline / (1 + pct / 100) - baseline;
                    for (int dr = -1; dr <= 1; dr++) {
                        for (int dc = -1; dc <= 1; dc++) {
                            int rr = r + dr, cc = c + dc;
                            if (rr >= 0 && cc >= 0 && rr < rows && cc < cols) {
                                multiplier[rr][cc] = 1 + pct / 100;
                            }
                        }
                    }
                    phase = Phase.ON;
                    stepOn = t;
                    onApplied = false;
                    status = String.format(Locale.ROOT, "%s step at %.0f rpm / %.0f", stepType == StepType.ENRICH ? "Enrich" : "Lean", rpmAxis[c], loadAxis[r]);
                    return true;
                }
                status = "Hold steady";
                return false;
            }
            case ON:
                if (reason != null && reason != ExclusionFilter.Reason.TRANSIENT) {
                    return abort();
                }
                if (onApplied && t - stepOn >= STEP_ON_SECONDS) {
                    multiplier = Grids.filled(rows, cols, 1);
                    phase = Phase.OFF;
                    stepOff = t;
                    offApplied = false;
                    return true;
                }
                return false;
            case OFF:
                if (offApplied && t - stepOff >= STEP_OFF_SECONDS) {
                    analyse(st);
                    phase = Phase.IDLE;
                    steadyStart = Double.NaN;
                }
                return false;
            default:
                return false;
        }
    }

    private StepType chooseType(Sample s, AutotuneSettings st) {
        if (st.stepEnrich) {
            return StepType.ENRICH;
        }
        if (st.stepLean && s.load() <= st.stepLeanLoadMax && Double.isFinite(s.target())
            && Math.abs(s.lambda() / s.target() - 1) * 100 <= st.stepLeanLambdaWindowPercent) {
            return StepType.LEAN;
        }
        return null;
    }

    private void analyse(AutotuneSettings st) {
        double[] fall = edge(stepOn, stepOff, baseline, baseline + expected);
        double after = meanLambda(stepOff - 0.25, stepOff);
        double[] rise = edge(stepOff, stepOff + STEP_OFF_SECONDS, after, baseline);
        double reached = after - baseline;
        boolean sizeOk = expected != 0 && reached / expected > 0.4 && reached / expected < 2.0;
        List<double[]> ok = new ArrayList<>();
        for (double[] e : new double[][]{fall, rise}) {
            if (e != null && e[0] >= 0.02 && e[0] < 1.0 && e[1] >= 0 && e[1] < 1.0) {
                ok.add(e);
            }
        }
        if (!sizeOk || ok.isEmpty()) {
            rejected++;
            status = "Step rejected (" + (sizeOk ? "timing" : "wrong size") + ")";
            return;
        }
        double dead = 0, lag = 0;
        for (double[] e : ok) {
            dead += e[0];
            lag += e[1];
        }
        results.get(stepRow * cols + stepCol).add(new Measurement(dead / ok.size(), lag / ok.size(), stepType));
        lastTested = stepRow * cols + stepCol;
        status = String.format(Locale.ROOT, "Measured %.0f ms + lag %.0f ms", dead / ok.size() * 1000, lag / ok.size() * 1000);
    }

    /**
     * First order plus dead time from 25 % / 75 % crossings of a step from {@code from} to {@code to}
     * starting at {@code t0}: t25 = L + 0.2877 T, t75 = L + 1.3863 T.
     *
     * @return {dead time, time constant} or null
     */
    double[] edge(double t0, double t1, double from, double to) {
        double t25 = crossing(t0, t1 + 0.6, from + (to - from) * 0.25, to > from);
        double t75 = crossing(t0, t1 + 0.6, from + (to - from) * 0.75, to > from);
        if (!Double.isFinite(t25) || !Double.isFinite(t75) || t75 <= t25) {
            return null;
        }
        double T = (t75 - t25) / (Math.log(4) - Math.log(4.0 / 3));
        double L = (t25 - t0) - Math.log(4.0 / 3) * T;
        return new double[]{L, T};
    }

    private double crossing(double from, double to, double level, boolean rising) {
        double[] prev = null;
        for (double[] p : lambdaTrace) {
            if (p[0] < from) {
                prev = p;
                continue;
            }
            if (p[0] > to) {
                break;
            }
            if (prev != null && prev[0] >= from - 0.2) {
                boolean crossed = rising ? prev[1] < level && p[1] >= level : prev[1] > level && p[1] <= level;
                if (crossed) {
                    double f = (level - prev[1]) / (p[1] - prev[1]);
                    return prev[0] + (p[0] - prev[0]) * f;
                }
            }
            prev = p;
        }
        return Double.NaN;
    }

    private double meanLambda(double from, double to) {
        double s = 0;
        int n = 0;
        for (double[] p : lambdaTrace) {
            if (p[0] >= from && p[0] <= to) {
                s += p[1];
                n++;
            }
        }
        return n == 0 ? Double.NaN : s / n;
    }

    private double lambdaNoise(double t, double window) {
        double mean = meanLambda(t - window, t);
        double s = 0;
        int n = 0;
        for (double[] p : lambdaTrace) {
            if (p[0] >= t - window) {
                s += (p[1] - mean) * (p[1] - mean);
                n++;
            }
        }
        return n < 3 || !(mean > 0) ? 1 : Math.sqrt(s / n) / mean;
    }

    /** Times the ECU's own fuel cut; changes nothing. Credits the cell where the cut started. */
    private void passiveFuelCut(Sample s, ExclusionFilter.Reason reason, AutotuneSettings st) {
        if (!st.stepFuelCut || st.tuneMode == AutotuneSettings.TuneMode.VE) {
            cutStart = Double.NaN;
            return;
        }
        double t = s.time;
        boolean cut = reason == ExclusionFilter.Reason.FUEL_CUT;
        if (cut && !Double.isFinite(cutStart)) {
            cutStart = t;
            cutBaseline = meanLambda(t - 0.3, t);
            cutRow = (int) Math.round(Grids.position(loadAxis, s.load()));
            cutCol = (int) Math.round(Grids.position(rpmAxis, s.rpm()));
        }
        if (Double.isFinite(cutStart) && t - cutStart >= 1.5) {
            double top = meanLambda(t - 0.2, t);
            if (cut && top - cutBaseline > 0.3 && Double.isFinite(cutBaseline)) {
                double[] e = edge(cutStart, t - 0.6, cutBaseline, top);
                if (e != null && e[0] >= 0.02 && e[0] < 1.0) {
                    results.get(cutRow * cols + cutCol).add(new Measurement(e[0], e[1], StepType.FUEL_CUT));
                    status = String.format(Locale.ROOT, "Fuel cut: %.0f ms + lag %.0f ms", e[0] * 1000, e[1] * 1000);
                }
            }
            cutStart = cut ? Double.POSITIVE_INFINITY : Double.NaN;
        }
        if (!cut && cutStart == Double.POSITIVE_INFINITY) {
            cutStart = Double.NaN;
        }
    }

    /** Built delay table: measured cells use their median, the rest a least-squares fit of a + b/(rpm × load). */
    public static final class Built {
        public final double[][] deadTime;
        public final boolean[][] measured;
        public final double a;
        public final double b;
        public final double lag;

        Built(double[][] deadTime, boolean[][] measured, double a, double b, double lag) {
            this.deadTime = deadTime;
            this.measured = measured;
            this.a = a;
            this.b = b;
            this.lag = lag;
        }
    }

    public Built build(AutotuneSettings st) {
        double sx = 0, sy = 0, sxx = 0, sxy = 0;
        int n = 0;
        List<Double> lags = new ArrayList<>();
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                for (Measurement m : results.get(r * cols + c)) {
                    double x = 1 / (Math.max(1, rpmAxis[c]) * Math.max(1, loadAxis[r]));
                    sx += x;
                    sy += m.deadTime;
                    sxx += x * x;
                    sxy += x * m.deadTime;
                    n++;
                    lags.add(m.lag);
                }
            }
        }
        double a = st.delayA, b = st.delayB;
        if (n >= 3 && n * sxx - sx * sx > 0) {
            b = (n * sxy - sx * sy) / (n * sxx - sx * sx);
            a = (sy - b * sx) / n;
            if (b < 0) {
                b = 0;
                a = sy / n;
            }
        }
        double[][] table = new double[rows][cols];
        boolean[][] measured = new boolean[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                List<Measurement> list = results.get(r * cols + c);
                if (!list.isEmpty()) {
                    List<Double> d = new ArrayList<>();
                    for (Measurement m : list) {
                        d.add(m.deadTime);
                    }
                    table[r][c] = median(d);
                    measured[r][c] = true;
                } else {
                    table[r][c] = a + b / (Math.max(1, rpmAxis[c]) * Math.max(1, loadAxis[r]));
                }
            }
        }
        double lag = lags.isEmpty() ? st.delayLag : median(lags);
        return new Built(table, measured, a, b, lag);
    }

    /** Smooths the fitted (not measured) cells of a built table towards their neighbours. */
    public static void smooth(Built built) {
        double[][] src = Grids.copy(built.deadTime);
        int rows = src.length, cols = src[0].length;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (built.measured[r][c]) {
                    continue;
                }
                double s = 0;
                int n = 0;
                for (int dr = -1; dr <= 1; dr++) {
                    for (int dc = -1; dc <= 1; dc++) {
                        int rr = r + dr, cc = c + dc;
                        if (rr >= 0 && cc >= 0 && rr < rows && cc < cols) {
                            s += src[rr][cc];
                            n++;
                        }
                    }
                }
                built.deadTime[r][c] = 0.5 * src[r][c] + 0.5 * s / n;
            }
        }
    }

    static double median(List<Double> v) {
        List<Double> s = new ArrayList<>(v);
        Collections.sort(s);
        int n = s.size();
        return n == 0 ? Double.NaN : n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
    }

    public void clearResults() {
        for (List<Measurement> l : results) {
            l.clear();
        }
        rejected = 0;
        lastTested = -1;
    }
}
