package com.rusefi.ui.widgets.tune.autotune;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * One autotune session for one VE table: live samples go through the exclusion filter,
 * get paired with the operating point from one lambda delay earlier and are learned.
 * Holds everything the GUI shows besides the table itself: why learning is off,
 * a short lambda history and the warnings. Use from one thread (the Swing EDT).
 */
public final class AutotuneSession {
    public static final double CHART_SECONDS = 12;

    /** What happened to one sample; for the chart and the status line */
    public static final class Point {
        public final double time;
        public final double lambda;
        public final double target;
        public final ExclusionFilter.Reason reason;
        public final boolean delayStep;

        Point(double time, double lambda, double target, ExclusionFilter.Reason reason, boolean delayStep) {
            this.time = time;
            this.lambda = lambda;
            this.target = target;
            this.reason = reason;
            this.delayStep = delayStep;
        }
    }

    public interface TargetLookup {
        /** Target lambda for this sample, NaN when unknown */
        double target(Sample s);
    }

    private final Roles roles;
    private AutotuneSettings settings;
    private final VeLearner learner;
    private final LambdaDelay delay;
    private final LambdaDelay.History history = new LambdaDelay.History(600);
    private final ExclusionFilter filter = new ExclusionFilter();
    private final List<ExclusionFilter.Extra> extras = new ArrayList<>();
    private final TargetLookup targetLookup;
    private final Deque<Point> chart = new ArrayDeque<>();
    private final List<String> warnings = new ArrayList<>();
    private final ResidualHints hints;
    private DelayTester delayTester;
    private boolean running;
    private ExclusionFilter.Reason lastReason = ExclusionFilter.Reason.PAUSED;
    private double lastTime = Double.NaN;
    private double prevRpm = Double.NaN;
    private double prevLoad = Double.NaN;
    private double prevTps = Double.NaN;
    private double lastSampleTime = Double.NaN;
    private double lastFactor = Double.NaN;
    private double lastFuelCutTime = Double.NaN;
    private double learningSeconds;
    private double drivingSeconds;
    private double tunedDrivingSeconds;
    private double[] livePosition;

    public AutotuneSession(Roles roles, AutotuneSettings settings, VeLearner learner, TargetLookup targetLookup) {
        this.roles = roles;
        this.settings = settings.copy();
        this.learner = learner;
        this.targetLookup = targetLookup;
        this.delay = new LambdaDelay(learner.rpmAxis, learner.loadAxis, settings);
        this.hints = new ResidualHints();
        learner.setListener(this::warn);
    }

    public void setDelayTester(DelayTester tester) {
        this.delayTester = tester;
    }

    public DelayTester delayTester() {
        return delayTester;
    }

    public void addExtraFilter(ExclusionFilter.Extra extra) {
        extras.add(extra);
    }

    public void setSettings(AutotuneSettings s) {
        settings = s.copy();
        learner.setSettings(s);
        if (!delay.usesTable()) {
            delay.configure(s);
        }
    }

    public AutotuneSettings settings() {
        return settings;
    }

    public Roles roles() {
        return roles;
    }

    public VeLearner learner() {
        return learner;
    }

    public LambdaDelay delay() {
        return delay;
    }

    public ExclusionFilter filter() {
        return filter;
    }

    public ResidualHints hints() {
        return hints;
    }

    public void setRunning(boolean running) {
        if (this.running && !running) {
            learner.finishVisit();
            if (delayTester != null) {
                delayTester.abort();
            }
        }
        this.running = running;
    }

    public boolean isRunning() {
        return running;
    }

    public ExclusionFilter.Reason lastReason() {
        return lastReason;
    }

    public double lastFactor() {
        return lastFactor;
    }

    /** Fractional [rpm index, load index] of the latest sample, or null */
    public double[] livePosition() {
        return livePosition;
    }

    public Deque<Point> chart() {
        return chart;
    }

    public List<String> warnings() {
        return warnings;
    }

    void warn(String message) {
        warnings.add(message);
        if (warnings.size() > 50) {
            warnings.remove(0);
        }
    }

    /** Share of driving time spent in tuned or locked cells, 0..1 */
    /** Reset progress: every cell's samples, hits and auto-lock start again, and the driving-time counts. */
    public void resetProgress() {
        java.util.List<int[]> all = new java.util.ArrayList<>();
        for (int r = 0; r < learner.rows; r++) {
            for (int c = 0; c < learner.cols; c++) {
                all.add(new int[]{r, c});
            }
        }
        learner.resetStatistics(all);
        drivingSeconds = 0;
        tunedDrivingSeconds = 0;
        learningSeconds = 0;
    }

    public double tunedTimeShare() {
        return drivingSeconds <= 0 ? 0 : tunedDrivingSeconds / drivingSeconds;
    }

    public double learningSeconds() {
        return learningSeconds;
    }

    /**
     * Feeds one live sample.
     *
     * @return true when the VE table changed and should be written to the ECU
     */
    public boolean process(Sample s) {
        double t = s.time;
        double dt = Double.isFinite(lastTime) ? Math.max(0, Math.min(1, t - lastTime)) : 0;
        lastTime = t;
        s.setTarget(targetLookup.target(s));

        double rpm = s.rpm(), load = s.load();
        if (Double.isFinite(rpm) && Double.isFinite(load)) {
            history.add(t, rpm, load);
            livePosition = new double[]{Grids.position(learner.rpmAxis, rpm), Grids.position(learner.loadAxis, load)};
            if (rpm >= settings.crankingRpm) {
                drivingSeconds += dt;
                int r = (int) Math.round(livePosition[1]), c = (int) Math.round(livePosition[0]);
                if (learner.isTunedOrLocked(r, c)) {
                    tunedDrivingSeconds += dt;
                }
            }
        } else {
            livePosition = null;
        }

        ExclusionFilter.Reason reason = filter.check(s, settings, extras);
        // [tag:fuel_cut_exhaust_wait] after a fuel cut the exhaust up to the sensor is full of air: the
        // wideband reads lean for about one lambda delay, whatever the VE. Time-based, so it ends even when the
        // table is far off (waiting for lambda to come near target could block learning for good).
        if (filter.activeConditions().contains(ExclusionFilter.Reason.FUEL_CUT)) {
            lastFuelCutTime = t;
        } else if (reason == null && Double.isFinite(lastFuelCutTime)
            && t - lastFuelCutTime < delay.deadTime(rpm, load) + 3 * delay.lag()) {
            // dead time plus three sensor time constants: about 95 % of the way back
            reason = ExclusionFilter.Reason.FUEL_CUT;
        }
        boolean stepping = delayTester != null && delayTester.isStepping();
        boolean changed = false;
        if (reason != ExclusionFilter.Reason.FUEL_CUT
            && Double.isFinite(s.lambda()) && Double.isFinite(s.target())) {
            learner.checkLean(t, load, s.lambda(), s.target());
        }
        if (delayTester != null && running) {
            changed |= delayTester.process(s, reason, settings);
        }

        boolean tuneVe = settings.tuneMode != AutotuneSettings.TuneMode.LAMBDA_DELAY;
        if (!running) {
            reason = ExclusionFilter.Reason.PAUSED;
        } else if (reason == null && stepping) {
            reason = ExclusionFilter.Reason.DELAY_STEP;
        } else if (reason == null && !tuneVe) {
            reason = ExclusionFilter.Reason.PAUSED;
        }

        lastFactor = Double.NaN;
        if (reason == null) {
            double[] p = delay.pairedPoint(history, t, rpm, load);
            double factor = s.lambda() / s.target() * s.egoFactor();
            if (p != null && Double.isFinite(factor)) {
                double px = Grids.position(learner.rpmAxis, p[0]);
                double py = Grids.position(learner.loadAxis, p[1]);
                double weight = settings.steadinessWeighting ? steadiness(t, rpm, load) : 1;
                lastFactor = factor;
                changed |= learner.learn(t, px, py, factor, weight);
                hints.add(s, factor, learner, (int) Math.round(py), (int) Math.round(px));
                learningSeconds += dt;
            }
        } else {
            learner.finishVisit();
            // throttle transients are not learned from, but their error feeds the tip-in / lift-off hints
            double tps = s.get(Roles.Role.TPS);
            if (running && (reason == ExclusionFilter.Reason.TRANSIENT || reason == ExclusionFilter.Reason.ACCEL_ENRICH)
                && Double.isFinite(tps) && Double.isFinite(prevTps) && tps != prevTps && livePosition != null) {
                double factor = s.lambda() / s.target() * s.egoFactor();
                if (Double.isFinite(factor)) {
                    hints.addTransient(factor, learner, (int) Math.round(livePosition[1]), (int) Math.round(livePosition[0]), tps > prevTps);
                }
            }
        }
        prevTps = s.get(Roles.Role.TPS);
        lastReason = reason;
        prevRpm = rpm;
        prevLoad = load;
        lastSampleTime = t;

        chart.addLast(new Point(t, s.lambda(), s.target(), reason, stepping));
        while (!chart.isEmpty() && chart.peekFirst().time < t - CHART_SECONDS) {
            chart.removeFirst();
        }
        return changed;
    }

    private double steadiness(double t, double rpm, double load) {
        double dt = t - lastSampleTime;
        if (!(dt > 0) || !Double.isFinite(prevRpm) || !Double.isFinite(prevLoad)) {
            return 1;
        }
        double rpmRate = Math.abs(rpm - prevRpm) / dt / 500;
        double loadRate = Math.abs(load - prevLoad) / dt / 30;
        return 1 / (1 + rpmRate * rpmRate + loadRate * loadRate);
    }
}
