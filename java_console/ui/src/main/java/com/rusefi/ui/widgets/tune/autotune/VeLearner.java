package com.rusefi.ui.widgets.tune.autotune;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Learns a VE table from correction factors {@code measured lambda / target lambda × EGO}.
 * <p>
 * Each sample is credited to the cells around its (delay-paired) operating point. A cell keeps a
 * reservoir of recent weighted factors; whenever its VE changes, the stored factors are rescaled
 * so they describe the error that remains with the new value. Changes respect the authority limits,
 * spread to neighbours, and go into an undo history. Locked cells never change; they keep being
 * measured for drift. Not thread safe: use from one thread.
 */
public final class VeLearner {
    public enum Status {
        NO_DATA("No data"), ESTIMATED("Estimated"), LEARNING("Learning"), NEARLY("Nearly"), TUNED("Tuned"),
        AT_LIMIT("At limit"), LOCKED("Locked"), AUTO_LOCKED("Auto-locked"), DRIFTING("Drifting");

        public final String label;

        Status(String label) {
            this.label = label;
        }
    }

    public interface Listener {
        void warning(String message);
    }

    static final int RESERVOIR = 48;

    static final class Cell {
        final double[] factor = new double[RESERVOIR];
        final double[] weight = new double[RESERVOIR];
        int head;
        int size;
        double weightSum;
        /** accuracy-weighted hits: confidence, status and the progress pie [tag:weighted_hits] */
        double hitSum;
        /** samples within a quarter cell of the centre, where the neighbours barely affect the ECU's VE */
        double centreSum;
        double centreWeight;
        double lastUpdate = Double.NEGATIVE_INFINITY;
        boolean atLimit;
        boolean locked;
        boolean autoLocked;
        boolean drifting;
        boolean estimated;
        double authority = 1;
        boolean allowed = true;
        // drift watch
        double visitSum;
        int visitCount;
        int driftStreak;
        int driftSign;
        int visits;

        /**
         * @param w      credit × steadiness, weights the average
         * @param credit share of this cell in the ECU's interpolated VE at the sample; confidence grows
         *               with credit², since a sample far from the cell says little about the cell itself
         * @param hit    0..1, how much the sample counts as a hit: near 1 when it was close to target
         */
        void add(double f, double w, double credit, double hit) {
            factor[head] = f;
            weight[head] = w;
            head = (head + 1) % RESERVOIR;
            size = Math.min(size + 1, RESERVOIR);
            weightSum += w * credit;
            hitSum += w * credit * hit;
        }

        void rescale(double ratio) {
            for (int i = 0; i < size; i++) {
                factor[i] /= ratio;
            }
            centreSum /= ratio;
        }

        void addCentre(double f, double w) {
            // exponential forgetting keeps the centre estimate current
            centreSum = centreSum * 0.995 + f * w;
            centreWeight = centreWeight * 0.995 + w;
        }

        double centreAverage() {
            return centreWeight > 0 ? centreSum / centreWeight : Double.NaN;
        }

        void clearStats() {
            head = size = 0;
            weightSum = 0;
            hitSum = 0;
            centreSum = centreWeight = 0;
            atLimit = false;
            visitSum = 0;
            visitCount = 0;
            driftStreak = 0;
            driftSign = 0;
            drifting = false;
        }

        double average(AutotuneSettings.Averaging how) {
            if (size == 0) {
                return Double.NaN;
            }
            if (how == AutotuneSettings.Averaging.MEAN) {
                double s = 0, w = 0;
                for (int i = 0; i < size; i++) {
                    s += factor[i] * weight[i];
                    w += weight[i];
                }
                return w > 0 ? s / w : Double.NaN;
            }
            Integer[] order = new Integer[size];
            for (int i = 0; i < size; i++) {
                order[i] = i;
            }
            Arrays.sort(order, (x, y) -> Double.compare(factor[x], factor[y]));
            double total = 0;
            for (int i = 0; i < size; i++) {
                total += weight[i];
            }
            if (how == AutotuneSettings.Averaging.MEDIAN) {
                double acc = 0;
                for (Integer i : order) {
                    acc += weight[i];
                    if (acc >= total / 2) {
                        return factor[i];
                    }
                }
                return factor[order[size - 1]];
            }
            // trimmed: drop 20 % of the weight at each end
            double lo = total * 0.2, hi = total * 0.8, acc = 0, s = 0, w = 0;
            for (Integer i : order) {
                double from = acc, to = acc + weight[i];
                double inside = Math.max(0, Math.min(to, hi) - Math.max(from, lo));
                s += factor[i] * inside;
                w += inside;
                acc = to;
            }
            return w > 0 ? s / w : average(AutotuneSettings.Averaging.MEDIAN);
        }
    }

    public static final class Change {
        public final int row;
        public final int col;
        public final double before;
        public final double after;

        Change(int row, int col, double before, double after) {
            this.row = row;
            this.col = col;
            this.before = before;
            this.after = after;
        }
    }

    public static final class Edit {
        public final double time;
        public final String label;
        public final List<Change> changes;

        Edit(double time, String label, List<Change> changes) {
            this.time = time;
            this.label = label;
            this.changes = changes;
        }
    }

    public final double[] rpmAxis;
    public final double[] loadAxis;
    public final int rows;
    public final int cols;
    private final double[][] original;
    private final double[][] value;
    private final double minValue;
    private final double maxValue;
    private final Cell[][] cells;
    private AutotuneSettings st;
    private final List<Edit> history = new ArrayList<>();
    private Listener listener = message -> {
    };
    private int visitRow = -1;
    private int visitCol = -1;
    private boolean leanAlarm;
    private double leanSince = Double.NaN;
    private double leanUntil = Double.NEGATIVE_INFINITY;
    private long version;

    public VeLearner(double[] rpmAxis, double[] loadAxis, double[][] ve, double minValue, double maxValue, AutotuneSettings st) {
        this.rpmAxis = rpmAxis.clone();
        this.loadAxis = loadAxis.clone();
        rows = loadAxis.length;
        cols = rpmAxis.length;
        if (ve.length != rows || ve[0].length != cols) {
            throw new IllegalArgumentException("VE table size differs from its axes");
        }
        original = Grids.copy(ve);
        value = Grids.copy(ve);
        this.minValue = minValue;
        this.maxValue = maxValue;
        this.st = st.copy();
        cells = new Cell[rows][cols];
        for (Cell[] row : cells) {
            for (int c = 0; c < cols; c++) {
                row[c] = new Cell();
            }
        }
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setSettings(AutotuneSettings st) {
        this.st = st.copy();
    }

    public AutotuneSettings settings() {
        return st;
    }

    /** Increases with every change of values, locks or statuses; for cheap repaint checks. */
    public long version() {
        return version;
    }

    public double value(int r, int c) {
        return value[r][c];
    }

    public double original(int r, int c) {
        return original[r][c];
    }

    public double[][] values() {
        return Grids.copy(value);
    }

    public double[][] originals() {
        return Grids.copy(original);
    }

    /** The ECU table was changed outside the autotuner: take its values, keep the statistics. */
    public void adoptExternalValues(double[][] ve) {
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (ve[r][c] != value[r][c] && value[r][c] > 0 && ve[r][c] > 0) {
                    cells[r][c].rescale(ve[r][c] / value[r][c]);
                }
                value[r][c] = ve[r][c];
            }
        }
        version++;
    }

    // ------------------------------------------------------------------ learning

    /** Cells and weights that a sample at fractional position (px, py) is credited to. */
    List<double[]> credits(double px, double py) {
        List<double[]> out = new ArrayList<>(4);
        int c0 = (int) Math.floor(px), r0 = (int) Math.floor(py);
        switch (st.crediting) {
            case NEAREST:
                out.add(new double[]{Math.round(py), Math.round(px), 1});
                break;
            case CENTRE: {
                double dx = Math.abs(px - Math.round(px)), dy = Math.abs(py - Math.round(py));
                if (dx <= 0.25 && dy <= 0.25) {
                    out.add(new double[]{Math.round(py), Math.round(px), 1});
                }
                break;
            }
            default: {
                double fx = px - c0, fy = py - r0;
                for (int dr = 0; dr <= 1; dr++) {
                    for (int dc = 0; dc <= 1; dc++) {
                        int r = Math.min(r0 + dr, rows - 1), c = Math.min(c0 + dc, cols - 1);
                        double w = (dr == 0 ? 1 - fy : fy) * (dc == 0 ? 1 - fx : fx);
                        if (w >= st.minCredit) {
                            out.add(new double[]{r, c, w});
                        }
                    }
                }
            }
        }
        return out;
    }

    /**
     * Learn from one accepted sample.
     *
     * @param px     fractional RPM index of the paired (delayed) operating point
     * @param py     fractional load index of the paired operating point
     * @param factor measured / target × EGO; above 1 means lean, more VE needed
     * @param weight steadiness weight 0..1
     * @return true when any VE value changed
     */
    public boolean learn(double time, double px, double py, double factor, double weight) {
        if (!Double.isFinite(px) || !Double.isFinite(py) || !(factor > 0.3 && factor < 3) || !(weight > 0)) {
            return false;
        }
        visit(Math.round(py), Math.round(px), factor, time);
        if (Math.abs(px - Math.round(px)) <= 0.25 && Math.abs(py - Math.round(py)) <= 0.25) {
            Cell centre = cells[(int) Math.round(py)][(int) Math.round(px)];
            if (!centre.locked && !centre.autoLocked) {
                centre.addCentre(factor, weight);
            }
        }
        boolean changed = false;
        double hit = hitWeight(factor);
        for (double[] cr : credits(px, py)) {
            int r = (int) cr[0], c = (int) cr[1];
            Cell cell = cells[r][c];
            if (cell.locked || cell.autoLocked) {
                continue;
            }
            cell.add(factor, cr[2] * weight, cr[2], hit);
            version++;
            if (time - cell.lastUpdate >= st.cellUpdateInterval) {
                changed |= update(r, c, time);
            }
        }
        return changed;
    }

    private void visit(long r, long c, double factor, double time) {
        int row = (int) r, col = (int) c;
        if (row != visitRow || col != visitCol) {
            finishVisit();
            visitRow = row;
            visitCol = col;
        }
        Cell cell = cells[row][col];
        if (cell.locked || cell.autoLocked) {
            cell.visitSum += factor;
            cell.visitCount++;
        }
    }

    /** Ends the current visit, e.g. when the filter blocks learning or the point leaves the cell. */
    public void finishVisit() {
        if (visitRow < 0) {
            return;
        }
        Cell cell = cells[visitRow][visitCol];
        if ((cell.locked || cell.autoLocked) && cell.visitCount >= st.minVisitSamples) {
            double err = cell.visitSum / cell.visitCount - 1;
            cell.visits++;
            if (Math.abs(err) * 100 > st.driftPercent) {
                int sign = err > 0 ? 1 : -1;
                cell.driftStreak = sign == cell.driftSign ? cell.driftStreak + 1 : 1;
                cell.driftSign = sign;
            } else {
                cell.driftStreak = 0;
                cell.driftSign = 0;
            }
            if (cell.driftStreak >= st.driftVisits && !cell.drifting) {
                cell.drifting = true;
                version++;
                listener.warning(String.format(java.util.Locale.ROOT,
                    "Locked cell %.0f rpm / %.0f load drifts %s (%d visits over %.0f %%)",
                    rpmAxis[visitCol], loadAxis[visitRow], err > 0 ? "lean" : "rich",
                    cell.driftStreak, st.driftPercent));
            }
        }
        cell.visitSum = 0;
        cell.visitCount = 0;
        visitRow = visitCol = -1;
    }

    private boolean update(int r, int c, double time) {
        Cell cell = cells[r][c];
        double avg = cell.average(st.averaging);
        // corrections go by the plain amount of evidence, so a cell far off target still corrects quickly
        double conf = evidence(r, c);
        if (!Double.isFinite(avg) || conf < 0.2) {
            return false;
        }
        double ratio;
        if (st.correction == AutotuneSettings.Correction.ABSOLUTE) {
            ratio = conf < 0.5 ? 1 : 1 + st.strength * (avg - 1);
        } else {
            ratio = 1 + st.strength * conf * (avg - 1);
        }
        cell.lastUpdate = time;
        boolean changed = false;
        if (Math.abs(ratio - 1) >= 0.001) {
            List<Change> changes = new ArrayList<>();
            double before = value[r][c];
            double after = constrain(r, c, before * ratio);
            if (after != before) {
                set(r, c, after, changes);
                spread(r, c, after / before - 1, changes);
                record(time, "Learned", changes);
                changed = true;
            }
        }
        if (st.autoLock && status(r, c) == Status.TUNED) {
            cell.autoLocked = true;
            version++;
        }
        return changed;
    }

    private void spread(int r0, int c0, double delta, List<Change> changes) {
        int radius = st.smoothRadiusCells;
        double rx = radius, ry = radius;
        if (st.smoothRadiusRpm > 0 || st.smoothRadiusLoad > 0) {
            rx = st.smoothRadiusRpm > 0 ? st.smoothRadiusRpm / step(rpmAxis, c0) : 0;
            ry = st.smoothRadiusLoad > 0 ? st.smoothRadiusLoad / step(loadAxis, r0) : 0;
            radius = (int) Math.ceil(Math.max(rx, ry));
        }
        if (radius <= 0 || st.spread <= 0) {
            return;
        }
        for (int dr = -radius; dr <= radius; dr++) {
            for (int dc = -radius; dc <= radius; dc++) {
                int r = r0 + dr, c = c0 + dc;
                if ((dr == 0 && dc == 0) || r < 0 || c < 0 || r >= rows || c >= cols) {
                    continue;
                }
                double nx = rx > 0 ? dc / rx : (dc == 0 ? 0 : Double.POSITIVE_INFINITY);
                double ny = ry > 0 ? dr / ry : (dr == 0 ? 0 : Double.POSITIVE_INFINITY);
                double d;
                switch (st.kernel) {
                    case CROSS:
                        if (dr != 0 && dc != 0) {
                            continue;
                        }
                        d = Math.max(Math.abs(nx), Math.abs(ny));
                        break;
                    case SQUARE:
                        d = Math.max(Math.abs(nx), Math.abs(ny));
                        break;
                    default:
                        d = Math.hypot(nx, ny);
                }
                if (!(d <= 1 + 1e-9)) {
                    continue;
                }
                double k = falloff(d) * st.spread;
                if (st.confidenceWeighted) {
                    k *= 1 - evidence(r, c);
                }
                if (k <= 0.001) {
                    continue;
                }
                Cell cell = cells[r][c];
                if (cell.locked || cell.autoLocked) {
                    continue;
                }
                double before = value[r][c];
                double after = constrain(r, c, before * (1 + delta * k));
                if (after != before) {
                    set(r, c, after, changes);
                }
            }
        }
    }

    private static double step(double[] axis, int i) {
        int lo = Math.max(0, i - 1), hi = Math.min(axis.length - 1, i + 1);
        return Math.max(1e-6, (axis[hi] - axis[lo]) / Math.max(1, hi - lo));
    }

    private double falloff(double d) {
        // d: 0 at the source, 1 at the radius edge; the direct neighbour of a radius-1 kernel gets the full share
        switch (st.falloff) {
            case FLAT:
                return 1;
            case GAUSSIAN:
                return Math.exp(-d * d * 1.5);
            default:
                return st.smoothRadiusCells <= 1 && st.smoothRadiusRpm <= 0 && st.smoothRadiusLoad <= 0 ? 1 : Math.max(0, 1.25 - d);
        }
    }

    /** Applies step, direction, total, region, neighbour and bend limits; marks the cell when a total limit holds it. */
    double constrain(int r, int c, double proposed) {
        Cell cell = cells[r][c];
        double current = value[r][c];
        if (!cell.allowed || cell.locked || cell.autoLocked || !(current > 0)) {
            return current;
        }
        double p = proposed;
        double step = st.maxStepPercent / 100;
        p = clamp(p, current * (1 - step), current * (1 + step));

        AutotuneSettings.Direction dir = leanAlarm ? AutotuneSettings.Direction.RICHER : st.direction;
        if (dir == AutotuneSettings.Direction.RICHER) {
            p = Math.max(p, current);
        } else if (dir == AutotuneSettings.Direction.LEANER) {
            p = Math.min(p, current);
        }

        double limit = totalLimitPercent(r, c);
        double lo = original[r][c] * (1 - limit / 100), hi = original[r][c] * (1 + limit / 100);
        double beforeTotal = p;
        p = clamp(p, Math.min(lo, current), Math.max(hi, current));
        // never push further outside a limit the value already exceeds
        if (current > hi) {
            p = Math.min(p, current);
        }
        if (current < lo) {
            p = Math.max(p, current);
        }
        boolean held = beforeTotal != p;

        if (st.neighbourDiffLimitPercent > 0) {
            double L = st.neighbourDiffLimitPercent / 100;
            int[][] n4 = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
            for (int[] d : n4) {
                int rr = r + d[0], cc = c + d[1];
                if (rr < 0 || cc < 0 || rr >= rows || cc >= cols) {
                    continue;
                }
                Cell n = cells[rr][cc];
                if (n.locked || n.autoLocked || evidence(rr, cc) >= 0.5) {
                    p = keepWithin(p, current, value[rr][cc] * (1 - L), value[rr][cc] * (1 + L));
                }
            }
        }
        if (st.maxBendPercent > 0) {
            double B = st.maxBendPercent / 100;
            if (c > 0 && c < cols - 1) {
                double mid = (value[r][c - 1] + value[r][c + 1]) / 2;
                p = keepWithin(p, current, mid * (1 - B), mid * (1 + B));
            }
            if (r > 0 && r < rows - 1) {
                double mid = (value[r - 1][c] + value[r + 1][c]) / 2;
                p = keepWithin(p, current, mid * (1 - B), mid * (1 + B));
            }
        }
        p = clamp(p, minValue, maxValue);
        if (cell.atLimit != held) {
            cell.atLimit = held;
            version++;
        }
        return p;
    }

    /** Clamp to [lo, hi], but a value already outside may still move towards the band, never away from it. */
    private static double keepWithin(double p, double current, double lo, double hi) {
        if (current >= lo && current <= hi) {
            return clamp(p, lo, hi);
        }
        if (current > hi) {
            return Math.min(p, current);
        }
        return Math.max(p, current);
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private void set(int r, int c, double v, List<Change> changes) {
        double before = value[r][c];
        if (v == before) {
            return;
        }
        if (before > 0 && v > 0) {
            cells[r][c].rescale(v / before);
        }
        value[r][c] = v;
        changes.add(new Change(r, c, before, v));
        version++;
    }

    private void record(double time, String label, List<Change> changes) {
        if (!changes.isEmpty()) {
            history.add(new Edit(time, label, Collections.unmodifiableList(changes)));
            if (history.size() > 5000) {
                history.subList(0, 1000).clear();
            }
        }
    }

    // ------------------------------------------------------------------ lean alarm

    /** Call for every sample with a valid lambda outside fuel cut, learning or not. */
    public void checkLean(double time, double load, double lambda, double target) {
        boolean lean = Double.isFinite(load) && load >= st.leanAlarmLoad && target > 0
            && (lambda / target - 1) * 100 > st.leanAlarmPercent;
        if (lean) {
            if (!Double.isFinite(leanSince)) {
                leanSince = time;
            }
            if (time - leanSince >= st.leanAlarmSeconds) {
                if (!leanAlarm) {
                    leanAlarm = true;
                    version++;
                    listener.warning(String.format(java.util.Locale.ROOT,
                        "Lean under load: λ %.3f vs target %.3f at load %.0f — richer-only until it clears", lambda, target, load));
                }
                leanUntil = time + 10;
            }
        } else {
            leanSince = Double.NaN;
            if (leanAlarm && time > leanUntil) {
                leanAlarm = false;
                version++;
            }
        }
    }

    public boolean isLeanAlarm() {
        return leanAlarm;
    }

    // ------------------------------------------------------------------ status

    /** How far, in %, the cell may move from its session-start value: authority × the region's limit. */
    public double totalLimitPercent(int r, int c) {
        double authority = cells[r][c].authority;
        double limit = st.maxTotalPercent * authority;
        if (rpmAxis[c] <= st.idleRpmMax && loadAxis[r] <= st.idleLoadMax) {
            limit = Math.min(limit, st.idleMaxTotalPercent * authority);
        }
        if (loadAxis[r] >= st.highLoadMin) {
            limit = Math.min(limit, st.highLoadMaxTotalPercent * authority);
        }
        return limit;
    }

    /**
     * Accuracy-weighted hits relative to {@link AutotuneSettings#hitsForFullConfidence}: a sample close to target
     * counts fully, one far off counts little. Drives status, auto-lock and the pie; corrections and smoothing
     * protection go by {@link #evidence}.
     */
    public double confidence(int r, int c) {
        return Math.min(1, cells[r][c].hitSum / Math.max(1e-6, st.hitsForFullConfidence));
    }

    /** Plain amount of evidence relative to {@link AutotuneSettings#samplesForFullConfidence}; gates corrections. */
    public double evidence(int r, int c) {
        return Math.min(1, cells[r][c].weightSum / Math.max(1e-6, st.samplesForFullConfidence));
    }

    public double hitsForFullConfidence() {
        return st.hitsForFullConfidence;
    }

    public double hitSum(int r, int c) {
        return cells[r][c].hitSum;
    }

    /**
     * How much one sample counts as a hit [tag:weighted_hits]: 1 up to {@code hitFullErrorPercent} of error,
     * falling linearly to {@code hitMinWeight} at {@code hitMinErrorPercent} and beyond.
     */
    double hitWeight(double factor) {
        if (!st.accuracyWeighting) {
            return 1;
        }
        double err = Math.abs(factor - 1) * 100;
        double full = st.hitFullErrorPercent;
        double low = Math.max(full + 0.01, st.hitMinErrorPercent);
        if (err <= full) {
            return 1;
        }
        if (err >= low) {
            return st.hitMinWeight;
        }
        return 1 - (1 - st.hitMinWeight) * (err - full) / (low - full);
    }

    /** Remaining average error of the cell as a factor (1 = on target), NaN without data. */
    public double averageFactor(int r, int c) {
        return cells[r][c].average(st.averaging);
    }

    public double weightSum(int r, int c) {
        return cells[r][c].weightSum;
    }

    public int sampleCount(int r, int c) {
        return cells[r][c].size;
    }

    public Status status(int r, int c) {
        Cell cell = cells[r][c];
        if (cell.drifting) {
            return Status.DRIFTING;
        }
        if (cell.autoLocked) {
            return Status.AUTO_LOCKED;
        }
        if (cell.locked) {
            return Status.LOCKED;
        }
        if (cell.weightSum <= 0) {
            return cell.estimated ? Status.ESTIMATED : Status.NO_DATA;
        }
        double conf = confidence(r, c);
        double err = Math.abs(cell.average(st.averaging) - 1) * 100;
        if (cell.atLimit && err > st.tunedBandPercent) {
            return Status.AT_LIMIT;
        }
        // tuned needs proof from the cell's centre: a blended sample's error partly belongs to the neighbours
        double centreErr = Math.abs(cell.centreAverage() - 1) * 100;
        if (conf >= 1 && err <= st.tunedBandPercent && cell.centreWeight >= st.samplesForFullConfidence / 4
            && centreErr <= st.tunedBandPercent) {
            return Status.TUNED;
        }
        if (conf >= 0.6 && err <= 2 * st.tunedBandPercent) {
            return Status.NEARLY;
        }
        return Status.LEARNING;
    }

    public Map<Status, Integer> statusCounts() {
        Map<Status, Integer> counts = new LinkedHashMap<>();
        for (Status s : Status.values()) {
            counts.put(s, 0);
        }
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                counts.merge(status(r, c), 1, Integer::sum);
            }
        }
        return counts;
    }

    public boolean isTunedOrLocked(int r, int c) {
        Status s = status(r, c);
        return s == Status.TUNED || s == Status.LOCKED || s == Status.AUTO_LOCKED;
    }

    // ------------------------------------------------------------------ cell flags

    public void setLocked(Collection<int[]> sel, boolean locked) {
        for (int[] rc : sel) {
            Cell cell = cells[rc[0]][rc[1]];
            cell.locked = locked;
            if (!locked) {
                cell.autoLocked = false;
                cell.drifting = false;
                cell.driftStreak = 0;
            }
        }
        version++;
    }

    public int lockTuned() {
        int n = 0;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (status(r, c) == Status.TUNED) {
                    cells[r][c].locked = true;
                    n++;
                }
            }
        }
        version++;
        return n;
    }

    public boolean isLocked(int r, int c) {
        return cells[r][c].locked || cells[r][c].autoLocked;
    }

    public void setAuthority(Collection<int[]> sel, double authority) {
        for (int[] rc : sel) {
            cells[rc[0]][rc[1]].authority = Math.max(0, authority);
        }
        version++;
    }

    public double authority(int r, int c) {
        return cells[r][c].authority;
    }

    public void setAllowed(Collection<int[]> sel, boolean allowed) {
        for (int[] rc : sel) {
            cells[rc[0]][rc[1]].allowed = allowed;
        }
        version++;
    }

    public boolean isAllowed(int r, int c) {
        return cells[r][c].allowed;
    }

    public void setEstimated(int r, int c, boolean estimated) {
        cells[r][c].estimated = estimated;
        version++;
    }

    public void resetStatistics(Collection<int[]> sel) {
        for (int[] rc : sel) {
            Cell cell = cells[rc[0]][rc[1]];
            cell.clearStats();
            cell.autoLocked = false;
        }
        version++;
    }

    // ------------------------------------------------------------------ hand edits and undo

    /** Hand edit: values go through the same history as learned changes. Locked cells are skipped. */
    public Edit setValues(double time, String label, Map<int[], Double> newValues) {
        List<Change> changes = new ArrayList<>();
        for (Map.Entry<int[], Double> e : newValues.entrySet()) {
            int r = e.getKey()[0], c = e.getKey()[1];
            if (isLocked(r, c) || e.getValue() == null || !Double.isFinite(e.getValue())) {
                continue;
            }
            set(r, c, clamp(e.getValue(), minValue, maxValue), changes);
        }
        record(time, label, changes);
        return changes.isEmpty() ? null : history.get(history.size() - 1);
    }

    public Map<int[], Double> changeByPercent(Collection<int[]> sel, double percent) {
        Map<int[], Double> out = new LinkedHashMap<>();
        for (int[] rc : sel) {
            out.put(rc, value[rc[0]][rc[1]] * (1 + percent / 100));
        }
        return out;
    }

    /** Bilinear fill of the selection's bounding box from its four corners. */
    public Map<int[], Double> interpolateSelection(Collection<int[]> sel) {
        int r0 = Integer.MAX_VALUE, r1 = -1, c0 = Integer.MAX_VALUE, c1 = -1;
        for (int[] rc : sel) {
            r0 = Math.min(r0, rc[0]);
            r1 = Math.max(r1, rc[0]);
            c0 = Math.min(c0, rc[1]);
            c1 = Math.max(c1, rc[1]);
        }
        Map<int[], Double> out = new LinkedHashMap<>();
        if (r1 < 0) {
            return out;
        }
        for (int[] rc : sel) {
            double fy = r1 == r0 ? 0 : (double) (rc[0] - r0) / (r1 - r0);
            double fx = c1 == c0 ? 0 : (double) (rc[1] - c0) / (c1 - c0);
            double top = value[r0][c0] * (1 - fx) + value[r0][c1] * fx;
            double bottom = value[r1][c0] * (1 - fx) + value[r1][c1] * fx;
            out.put(rc, top * (1 - fy) + bottom * fy);
        }
        return out;
    }

    /**
     * Smoothing preview: each cell moves towards the average of its 8 neighbours by {@code amount},
     * less where its own confidence is high. Locked cells stay; they still pull on their neighbours.
     */
    public Map<int[], Double> smooth(Collection<int[]> sel, double amount) {
        Map<int[], Double> out = new LinkedHashMap<>();
        for (int[] rc : sel) {
            int r = rc[0], c = rc[1];
            if (isLocked(r, c)) {
                continue;
            }
            double s = 0, w = 0;
            for (int dr = -1; dr <= 1; dr++) {
                for (int dc = -1; dc <= 1; dc++) {
                    int rr = r + dr, cc = c + dc;
                    if ((dr == 0 && dc == 0) || rr < 0 || cc < 0 || rr >= rows || cc >= cols) {
                        continue;
                    }
                    double k = dr == 0 || dc == 0 ? 1 : 0.5;
                    s += value[rr][cc] * k;
                    w += k;
                }
            }
            double a = amount * (st.confidenceWeighted ? 1 - 0.7 * evidence(r, c) : 1);
            out.put(rc, value[r][c] * (1 - a) + (s / w) * a);
        }
        return out;
    }

    /** Light smoothing of every unlocked, not fully trusted cell; offered before a burn. */
    public Edit finishingPass(double time) {
        List<int[]> all = new ArrayList<>();
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (evidence(r, c) < 1) {
                    all.add(new int[]{r, c});
                }
            }
        }
        return setValues(time, "Finishing pass", smooth(all, 0.3));
    }

    public List<Edit> history() {
        return Collections.unmodifiableList(history);
    }

    public boolean undoLast() {
        if (history.isEmpty()) {
            return false;
        }
        revert(history.remove(history.size() - 1));
        return true;
    }

    /** Undoes every change made in the last {@code seconds} before {@code now}. */
    public int undoSince(double now, double seconds) {
        int n = 0;
        while (!history.isEmpty() && history.get(history.size() - 1).time >= now - seconds) {
            revert(history.remove(history.size() - 1));
            n++;
        }
        return n;
    }

    private void revert(Edit e) {
        List<Change> ignored = new ArrayList<>();
        for (int i = e.changes.size() - 1; i >= 0; i--) {
            Change ch = e.changes.get(i);
            set(ch.row, ch.col, ch.before, ignored);
        }
        version++;
    }

    /** Back to the session's original values (undoable). */
    public Edit revertCells(double time, Collection<int[]> sel) {
        Map<int[], Double> m = new LinkedHashMap<>();
        for (int[] rc : sel) {
            m.put(rc, original[rc[0]][rc[1]]);
        }
        List<Change> changes = new ArrayList<>();
        for (Map.Entry<int[], Double> e : m.entrySet()) {
            set(e.getKey()[0], e.getKey()[1], e.getValue(), changes);
        }
        record(time, "Revert", changes);
        return changes.isEmpty() ? null : history.get(history.size() - 1);
    }

    public Edit revertAll(double time) {
        List<int[]> all = new ArrayList<>();
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                all.add(new int[]{r, c});
            }
        }
        return revertCells(time, all);
    }

    // ------------------------------------------------------------------ session state

    /** Statistics and flags for saving; the reservoir is reduced to its weighted mean. */
    public double[][][] exportState() {
        double[][][] s = new double[rows][cols][];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                Cell cell = cells[r][c];
                double avg = cell.average(AutotuneSettings.Averaging.MEAN);
                s[r][c] = new double[]{cell.weightSum, Double.isFinite(avg) ? avg : 1,
                    cell.locked ? 1 : 0, cell.autoLocked ? 1 : 0, cell.authority, cell.allowed ? 1 : 0,
                    cell.estimated ? 1 : 0, original[r][c], value[r][c], cell.hitSum};
            }
        }
        return s;
    }

    /** Restores statistics and flags saved by {@link #exportState()}; values are not changed here. */
    public void importState(double[][][] s) {
        if (s.length != rows || s[0].length != cols) {
            return;
        }
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                double[] v = s[r][c];
                if (v == null || v.length < 7) {
                    continue;
                }
                Cell cell = cells[r][c];
                cell.clearStats();
                if (v[0] > 0) {
                    // one summary sample carries the saved weight
                    // sessions saved before weighted hits carry no hit sum: count their samples as hits
                    double hits = v.length >= 10 ? v[9] : v[0];
                    cell.add(v[1], v[0], 1, Math.min(1, hits / v[0]));
                }
                cell.locked = v[2] > 0;
                cell.autoLocked = v[3] > 0;
                cell.authority = v[4];
                cell.allowed = v[5] > 0;
                cell.estimated = v[6] > 0;
                if (v.length >= 8 && v[7] > 0) {
                    original[r][c] = v[7];
                }
            }
        }
        version++;
    }
}
