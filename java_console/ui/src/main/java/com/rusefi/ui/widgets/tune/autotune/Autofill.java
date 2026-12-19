package com.rusefi.ui.widgets.tune.autotune;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Estimates untuned cells from tuned ones.
 * <p>
 * An engine-shaped prior (or the existing table, for a base map or earlier tune) is scaled to the
 * tuned cells; the ratio VE / prior is spread by inverse-distance weighting. Outside the tuned
 * range the prior's shape is damped to 60 % so the estimate cannot drift far. Learning cells are
 * blended by their progress. Tuned and locked cells are never changed. Rich margins are added last.
 */
public final class Autofill {
    public enum Induction {NA, TURBO, SUPERCHARGER}

    public enum Cams {FIXED, VVT_INTAKE, VVT_BOTH, SWITCHOVER}

    public enum Intake {SINGLE_THROTTLE, ITBS, VARIABLE_RUNNERS}

    public enum CamProfile {MILD, STOCK, AGGRESSIVE}

    public enum Start {FROM_SCRATCH, BASE_MAP, EARLIER_TUNE}

    public enum Scope {ALL_NOT_TUNED, NO_DATA_ONLY, SELECTION}

    /** Engine and options from the dialog; {@link #fromTune} marks values read from the tune */
    public static final class Options {
        public Induction induction = Induction.NA;
        public double maxBoostKpa = 200;
        public Cams cams = Cams.FIXED;
        public Intake intake = Intake.SINGLE_THROTTLE;
        public CamProfile camProfile = CamProfile.STOCK;
        public double peakTorqueRpm = 4500;
        public double redline = 6500;
        public Start start = Start.FROM_SCRATCH;
        /** 0 = follow the model, 1 = keep the current values' shape */
        public double modelVsCurrent = 0;
        /** 0..1 */
        public double smoothness = 0.5;
        public Scope scope = Scope.ALL_NOT_TUNED;
        public List<int[]> selection = new ArrayList<>();
        public double richHighLoadPercent = 8;
        public double richOverrunPercent = 0;
        public double richOtherPercent = 3;
        public double richIdlePercent = 0;
        /** Rows above this load are left alone; NaN = no limit */
        public double neverAboveLoad = Double.NaN;
        public final Map<String, Boolean> fromTune = new LinkedHashMap<>();
    }

    public static final class Result {
        public final Map<int[], Double> values = new LinkedHashMap<>();
        public final double[][] plusMinus;
        /** Leave-one-out error inside the driven area, %; NaN with too few tuned cells */
        public double insideError = Double.NaN;
        /** Error growth per cell of distance from the nearest tuned cell, % */
        public double errorPerCell = Double.NaN;
        public int anchors;

        Result(int rows, int cols) {
            plusMinus = Grids.filled(rows, cols, Double.NaN);
        }
    }

    private final VeLearner learner;
    private final AutotuneSettings st;

    public Autofill(VeLearner learner, AutotuneSettings st) {
        this.learner = learner;
        this.st = st;
    }

    double prior(Options o, int r, int c) {
        if (o.start != Start.FROM_SCRATCH) {
            return learner.original(r, c);
        }
        double rpm = learner.rpmAxis[c], load = learner.loadAxis[r];
        double pk = Math.max(1000, o.peakTorqueRpm);
        double width = o.cams == Cams.FIXED ? 0.55 : o.cams == Cams.SWITCHOVER ? 0.7 : 0.8;
        if (o.camProfile == CamProfile.AGGRESSIVE) {
            width *= 0.8;
        } else if (o.camProfile == CamProfile.MILD) {
            width *= 1.15;
        }
        if (o.intake == Intake.VARIABLE_RUNNERS) {
            width *= 1.15;
        }
        double x = (rpm - pk) / pk / width;
        double fRpm = Math.max(0.55, 1 - 0.35 * x * x * (rpm > pk ? 1.3 : 1));
        if (rpm > o.redline) {
            fRpm *= Math.max(0.7, 1 - (rpm - o.redline) / o.redline);
        }
        double fLoad;
        double l = Math.max(0, load);
        if (o.induction == Induction.NA) {
            fLoad = 0.72 + 0.28 * Math.min(l, 100) / 100;
        } else {
            fLoad = 0.72 + 0.28 * Math.min(l, 100) / 100 + 0.05 * Math.max(0, Math.min(l, o.maxBoostKpa) - 100) / 100;
        }
        if (o.intake == Intake.ITBS && l < 50) {
            fLoad *= 0.9 + 0.1 * l / 50;
        }
        return 100 * fRpm * fLoad;
    }

    private boolean isAnchor(int r, int c) {
        return learner.isTunedOrLocked(r, c);
    }

    public Result run(Options o) {
        int rows = learner.rows, cols = learner.cols;
        Result res = new Result(rows, cols);
        double[][] p = new double[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                p[r][c] = Math.max(1e-6, prior(o, r, c));
            }
        }
        List<int[]> anchors = new ArrayList<>();
        int rMin = rows, rMax = -1, cMin = cols, cMax = -1;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (isAnchor(r, c)) {
                    anchors.add(new int[]{r, c});
                    rMin = Math.min(rMin, r);
                    rMax = Math.max(rMax, r);
                    cMin = Math.min(cMin, c);
                    cMax = Math.max(cMax, c);
                }
            }
        }
        res.anchors = anchors.size();
        if (anchors.isEmpty()) {
            return res;
        }
        // damped prior outside the tuned range
        double[][] dp = new double[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int rr = Math.max(rMin, Math.min(rMax, r)), cc = Math.max(cMin, Math.min(cMax, c));
                dp[r][c] = (rr == r && cc == c) ? p[r][c] : p[rr][cc] * (1 + 0.6 * (p[r][c] / p[rr][cc] - 1));
            }
        }
        double power = 1.5 + 2 * (1 - o.smoothness);

        // leave-one-out accuracy
        List<double[]> errs = new ArrayList<>();
        if (anchors.size() >= 4) {
            for (int[] a : anchors) {
                double est = estimate(a[0], a[1], anchors, a, dp, power);
                double nearest = nearestDistance(a[0], a[1], anchors, a);
                if (Double.isFinite(est)) {
                    errs.add(new double[]{nearest, Math.abs(est / learner.value(a[0], a[1]) - 1) * 100});
                }
            }
        }
        if (errs.size() >= 3) {
            List<Double> inside = new ArrayList<>();
            double sx = 0, sy = 0, sxx = 0, sxy = 0;
            for (double[] e : errs) {
                if (e[0] <= 1.5) {
                    inside.add(e[1]);
                }
                sx += e[0];
                sy += e[1];
                sxx += e[0] * e[0];
                sxy += e[0] * e[1];
            }
            int n = errs.size();
            res.insideError = inside.isEmpty() ? sy / n : DelayTester.median(inside);
            double den = n * sxx - sx * sx;
            res.errorPerCell = den > 0 ? Math.max(0, (n * sxy - sx * sy) / den) : 1;
        }

        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (!inScope(o, r, c) || isAnchor(r, c) || learner.isLocked(r, c)) {
                    continue;
                }
                if (Double.isFinite(o.neverAboveLoad) && learner.loadAxis[r] > o.neverAboveLoad) {
                    continue;
                }
                double est = estimate(r, c, anchors, null, dp, power);
                if (!Double.isFinite(est)) {
                    continue;
                }
                if (o.start != Start.FROM_SCRATCH && o.modelVsCurrent > 0) {
                    est = est * (1 - o.modelVsCurrent) + learner.value(r, c) * o.modelVsCurrent;
                }
                boolean outside = r < rMin || r > rMax || c < cMin || c > cMax;
                est *= 1 + margin(o, r, c, outside) / 100;
                double conf = learner.confidence(r, c);
                est = conf * learner.value(r, c) + (1 - conf) * est;
                res.values.put(new int[]{r, c}, est);
                double d = nearestDistance(r, c, anchors, null);
                res.plusMinus[r][c] = Double.isFinite(res.insideError)
                    ? res.insideError + (Double.isFinite(res.errorPerCell) ? res.errorPerCell : 1) * Math.max(0, d - 1) : Double.NaN;
            }
        }
        return res;
    }

    private boolean inScope(Options o, int r, int c) {
        switch (o.scope) {
            case NO_DATA_ONLY:
                VeLearner.Status s = learner.status(r, c);
                return s == VeLearner.Status.NO_DATA || s == VeLearner.Status.ESTIMATED;
            case SELECTION:
                for (int[] rc : o.selection) {
                    if (rc[0] == r && rc[1] == c) {
                        return true;
                    }
                }
                return false;
            default:
                return true;
        }
    }

    double margin(Options o, int r, int c, boolean outside) {
        double rpm = learner.rpmAxis[c], load = learner.loadAxis[r];
        if (rpm <= st.idleRpmMax && load <= st.idleLoadMax) {
            return o.richIdlePercent;
        }
        if (load >= st.highLoadMin) {
            return o.richHighLoadPercent;
        }
        if (load <= 35 && rpm >= 2500) {
            return o.richOverrunPercent;
        }
        return outside ? o.richOtherPercent : 0;
    }

    private double estimate(int r, int c, List<int[]> anchors, int[] skip, double[][] dp, double power) {
        double s = 0, w = 0;
        for (int[] a : anchors) {
            if (a == skip) {
                continue;
            }
            double d = Math.hypot(a[0] - r, a[1] - c);
            double ratio = learner.value(a[0], a[1]) / dp[a[0]][a[1]];
            if (d < 1e-9) {
                return ratio * dp[r][c];
            }
            double k = 1 / Math.pow(d, power);
            s += ratio * k;
            w += k;
        }
        return w > 0 ? s / w * dp[r][c] : Double.NaN;
    }

    private static double nearestDistance(int r, int c, List<int[]> anchors, int[] skip) {
        double best = Double.POSITIVE_INFINITY;
        for (int[] a : anchors) {
            if (a != skip) {
                best = Math.min(best, Math.hypot(a[0] - r, a[1] - c));
            }
        }
        return best;
    }

    /** Accepts a result into the learner (undoable) and marks the filled cells as estimated. */
    public static void accept(VeLearner learner, Result result, double time) {
        learner.setValues(time, "Autofill", result.values);
        for (int[] rc : result.values.keySet()) {
            if (learner.status(rc[0], rc[1]) == VeLearner.Status.NO_DATA) {
                learner.setEstimated(rc[0], rc[1], true);
            }
        }
    }
}
