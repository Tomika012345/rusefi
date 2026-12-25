package com.rusefi.ui.widgets.tune.autotune;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * Measures how late the wideband sees a fuel change wherever the driver holds the engine steady.
 * <p>
 * Nothing steps until the driver agreed ({@link #setArmed}): each step changes the mixture suddenly
 * and the car can bog or jump. Then any cell is a test point: once rpm and load stay within 0.4 of a
 * cell for the steady time (twice as long below 1500 rpm, where the delay is long and lambda noisier),
 * a step runs there, until that cell has enough results.
 * <p>
 * Enrich step: VE of the 3×3 cells around the operating point is raised for under a second.
 * Lean step: VE lowered, only at low load and with lambda near target. Fuel cut: passive, times
 * the ECU's own DFCO. Both edges of a step are timed from interpolated 25 % / 75 % crossings and
 * fitted as first order plus dead time. The temporary VE change is always undone, also on abort.
 * <p>
 * {@link #build} fills the whole table: a fit of a + b/(rpm × load) to every result (engine cycle and
 * sensor in a, exhaust travel in b), plus each tested cell's remaining error spread to its neighbours.
 * Its coverage counts tested cells, cells next to them and cells between them (inside the outline of
 * the tested points); the session fills the table once that reaches the set share.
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
    private boolean armed;
    private double startRowPos;
    private double startColPos;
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

    public DelayTester(double[] rpmAxis, double[] loadAxis) {
        this.rpmAxis = rpmAxis;
        this.loadAxis = loadAxis;
        rows = loadAxis.length;
        cols = rpmAxis.length;
        multiplier = Grids.filled(rows, cols, 1);
        for (int i = 0; i < rows * cols; i++) {
            results.add(new ArrayList<>());
        }
    }

    /** Steps may run only after the driver agreed to sudden mixture changes; disarming undoes a step. */
    public boolean setArmed(boolean armed) {
        this.armed = armed;
        return !armed && abort();
    }

    public boolean isArmed() {
        return armed;
    }

    /** The cell has results, or a step is being prepared or run there. */
    public boolean isTested(int r, int c) {
        return !results.get(r * cols + c).isEmpty() || (phase != Phase.IDLE && r == stepRow && c == stepCol);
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
        if (!armed) {
            status = "Waiting for your OK to step the mixture";
            return abort();
        }
        double rpm = s.rpm(), load = s.load();
        if (!Double.isFinite(rpm) || !Double.isFinite(load)) {
            return abort();
        }
        double rowPos = Grids.position(loadAxis, load);
        double colPos = Grids.position(rpmAxis, rpm);
        int r = (int) Math.round(rowPos);
        int c = (int) Math.round(colPos);
        boolean lowRpm = rpm < 1500;
        double steadySeconds = st.delaySteadySeconds * (lowRpm ? 2 : 1);
        switch (phase) {
            case IDLE:
            case STEADY: {
                boolean done = state(r, c, st.testsPerCell) == CellState.ENOUGH;
                boolean candidate = reason == null && !done && chooseType(s, st) != null;
                boolean moved = phase == Phase.STEADY
                    && (Math.abs(rowPos - startRowPos) > 0.4 || Math.abs(colPos - startColPos) > 0.4);
                if (!candidate || moved) {
                    phase = Phase.IDLE;
                    steadyStart = Double.NaN;
                    status = done ? "Tested here: hold another rpm / load" : "Hold rpm and load steady to test";
                    if (!candidate) {
                        return false;
                    }
                }
                if (phase == Phase.IDLE) {
                    phase = Phase.STEADY;
                    steadyStart = t;
                    startRowPos = rowPos;
                    startColPos = colPos;
                    stepRow = r;
                    stepCol = c;
                }
                if (t - steadyStart >= steadySeconds && lambdaNoise(t, steadySeconds) < (lowRpm ? 0.02 : 0.01)) {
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
                status = String.format(Locale.ROOT, "Holding %.0f rpm / %.0f: %.1f of %.1f s",
                    rpmAxis[stepCol], loadAxis[stepRow], t - steadyStart, steadySeconds);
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

    /**
     * A filled delay table: tested cells keep their median, the rest follow the fitted curve plus the
     * neighbouring cells' remaining error. {@code covered} marks tested cells, cells next to them and
     * cells between them; {@code coverage} is their share of the table.
     */
    public static final class Built {
        public final double[][] deadTime;
        public final boolean[][] measured;
        public final boolean[][] covered;
        public final double coverage;
        public final int points;
        public final double a;
        public final double b;
        public final double lag;

        Built(double[][] deadTime, boolean[][] measured, boolean[][] covered, double coverage, int points,
              double a, double b, double lag) {
            this.deadTime = deadTime;
            this.measured = measured;
            this.covered = covered;
            this.coverage = coverage;
            this.points = points;
            this.a = a;
            this.b = b;
            this.lag = lag;
        }
    }

    /** How far, in cells, a tested cell's remaining error carries before the curve alone counts. */
    static final double RESIDUAL_REACH = 3;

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
        } else if (n > 0) {
            // too few points to fit both: keep the formula's shape, move it onto the results
            double offset = 0;
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols; c++) {
                    for (Measurement m : results.get(r * cols + c)) {
                        offset += m.deadTime - (a + b / (Math.max(1, rpmAxis[c]) * Math.max(1, loadAxis[r])));
                    }
                }
            }
            a += offset / n;
        }
        boolean[][] measured = new boolean[rows][cols];
        List<double[]> points = new ArrayList<>(); // {row, col, residual}
        double[][] model = new double[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                model[r][c] = a + b / (Math.max(1, rpmAxis[c]) * Math.max(1, loadAxis[r]));
                List<Measurement> list = results.get(r * cols + c);
                if (!list.isEmpty()) {
                    List<Double> d = new ArrayList<>();
                    for (Measurement m : list) {
                        d.add(m.deadTime);
                    }
                    measured[r][c] = true;
                    points.add(new double[]{r, c, median(d) - model[r][c]});
                }
            }
        }
        double[][] table = new double[rows][cols];
        double far = 1 / (RESIDUAL_REACH * RESIDUAL_REACH);
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                double residual = 0;
                double weights = far;
                boolean exact = false;
                for (double[] p : points) {
                    double d2 = (p[0] - r) * (p[0] - r) + (p[1] - c) * (p[1] - c);
                    if (d2 == 0) {
                        residual = p[2];
                        exact = true;
                        break;
                    }
                    residual += p[2] / d2;
                    weights += 1 / d2;
                }
                table[r][c] = Math.max(0.01, model[r][c] + (exact ? residual : residual / weights));
            }
        }
        boolean[][] covered = coveredCells(points, rows, cols);
        int count = 0;
        for (boolean[] row : covered) {
            for (boolean v : row) {
                count += v ? 1 : 0;
            }
        }
        double lag = lags.isEmpty() ? st.delayLag : median(lags);
        return new Built(table, measured, covered, count / (double) (rows * cols), points.size(), a, b, lag);
    }

    /**
     * Tested cells, their eight neighbours, and cells whose centre lies inside the outline (convex hull)
     * of the tested cells or within half a cell of it: between test points the table is interpolated,
     * outside them only extrapolated.
     */
    static boolean[][] coveredCells(List<double[]> points, int rows, int cols) {
        boolean[][] covered = new boolean[rows][cols];
        for (double[] p : points) {
            for (int dr = -1; dr <= 1; dr++) {
                for (int dc = -1; dc <= 1; dc++) {
                    int r = (int) p[0] + dr, c = (int) p[1] + dc;
                    if (r >= 0 && c >= 0 && r < rows && c < cols) {
                        covered[r][c] = true;
                    }
                }
            }
        }
        List<double[]> hull = hull(points);
        if (hull.size() < 2) {
            return covered;
        }
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (!covered[r][c] && (inside(hull, r, c) || distanceToOutline(hull, r, c) <= 0.5)) {
                    covered[r][c] = true;
                }
            }
        }
        return covered;
    }

    /** Convex hull of {row, col} points, counter-clockwise (monotone chain). */
    private static List<double[]> hull(List<double[]> points) {
        List<double[]> sorted = new ArrayList<>(points);
        sorted.sort((p, q) -> p[0] != q[0] ? Double.compare(p[0], q[0]) : Double.compare(p[1], q[1]));
        int n = sorted.size();
        if (n < 3) {
            return sorted;
        }
        double[][] h = new double[2 * n][];
        int k = 0;
        for (double[] p : sorted) {
            while (k >= 2 && cross(h[k - 2], h[k - 1], p) <= 0) {
                k--;
            }
            h[k++] = p;
        }
        for (int i = n - 2, lower = k + 1; i >= 0; i--) {
            double[] p = sorted.get(i);
            while (k >= lower && cross(h[k - 2], h[k - 1], p) <= 0) {
                k--;
            }
            h[k++] = p;
        }
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < k - 1; i++) {
            out.add(h[i]);
        }
        return out;
    }

    private static double cross(double[] o, double[] a, double[] b) {
        return (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0]);
    }

    private static boolean inside(List<double[]> hull, double r, double c) {
        if (hull.size() < 3) {
            return false;
        }
        double[] point = {r, c};
        for (int i = 0; i < hull.size(); i++) {
            if (cross(hull.get(i), hull.get((i + 1) % hull.size()), point) < 0) {
                return false;
            }
        }
        return true;
    }

    private static double distanceToOutline(List<double[]> hull, double r, double c) {
        double best = Double.POSITIVE_INFINITY;
        int edges = hull.size() == 2 ? 1 : hull.size();
        for (int i = 0; i < edges; i++) {
            double[] p = hull.get(i), q = hull.get((i + 1) % hull.size());
            double dr = q[0] - p[0], dc = q[1] - p[1];
            double len2 = dr * dr + dc * dc;
            double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, ((r - p[0]) * dr + (c - p[1]) * dc) / len2));
            double er = p[0] + t * dr - r, ec = p[1] + t * dc - c;
            best = Math.min(best, Math.sqrt(er * er + ec * ec));
        }
        return best;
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

    void addResultForTests(int r, int c, double deadTime, double lag) {
        results.get(r * cols + c).add(new Measurement(deadTime, lag, StepType.ENRICH));
    }

    public void clearResults() {
        for (List<Measurement> l : results) {
            l.clear();
        }
        rejected = 0;
        lastTested = -1;
    }
}
