package com.rusefi.ui.widgets.tune.autotune;

import java.awt.Color;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Decides whether a live sample may be learned from. Each condition has a hold-off: after it clears,
 * learning stays blocked for that many seconds. Conditions whose channel is not mapped are skipped.
 * Not thread safe: feed samples in time order from one thread.
 */
public final class ExclusionFilter {
    public enum Reason {
        NO_DATA("No live data", 0, AutotunePalette.muted()),
        CRANKING("Cranking / after start", 3, new Color(0x8d6e63)), // [tag:fixed_color] status/data colour with the same meaning in every theme
        WIDEBAND("Wideband not ready", 1, AutotunePalette.muted()),
        TRIGGER_ERROR("Trigger error", 1, new Color(0xb71c1c)), // [tag:fixed_color] status/data colour with the same meaning in every theme
        FUEL_CUT("Fuel cut", 0.3, new Color(0x5c6bc0)), // [tag:fixed_color] status/data colour with the same meaning in every theme
        ACCEL_ENRICH("Accel enrichment", 0.5, new Color(0xffb74d)), // [tag:fixed_color] status/data colour with the same meaning in every theme
        WALL_WETTING("Wall wetting", 0.5, new Color(0xffcc80)), // [tag:fixed_color] status/data colour with the same meaning in every theme
        TRANSIENT("Transient", 0.5, new Color(0xfff176)), // [tag:fixed_color] status/data colour with the same meaning in every theme
        OVERRUN("Overrun", 0.5, new Color(0x4fc3f7)), // [tag:fixed_color] status/data colour with the same meaning in every theme
        FILTER("Filter list", 0, new Color(0xa1887f)), // [tag:fixed_color] status/data colour with the same meaning in every theme
        DELAY_STEP("Lambda delay step", 0.2, new Color(0x4db6ac)), // [tag:fixed_color] status/data colour with the same meaning in every theme
        PAUSED("Paused", 0, AutotunePalette.border());

        public final String label;
        public final double defaultHoldOff;
        public final Color colour;

        Reason(String label, double defaultHoldOff, Color colour) {
            this.label = label;
            this.defaultHoldOff = defaultHoldOff;
            this.colour = colour;
        }
    }

    /** External checks (INI VeAnalyze filters, delay steps) */
    public interface Extra {
        Reason check(Sample s);
    }

    private double blockedUntil = Double.NEGATIVE_INFINITY;
    private Reason heldReason;
    private final EnumSet<Reason> activeNow = EnumSet.noneOf(Reason.class);

    private double prevTime = Double.NaN;
    private double prevTps = Double.NaN;
    private double prevMap = Double.NaN;
    private double prevRpm = Double.NaN;
    private double prevTriggerErrors = Double.NaN;
    private double runningSince = Double.NaN;
    private boolean sawCranking;
    private final double[] customBlockedUntil = new double[64];
    private double rpmBlockedUntil, mixtureBlockedUntil;
    private final List<String> blocking = new java.util.ArrayList<>();
    private boolean listHeld;

    /** Notes a filter-list row; true when it holds now. */
    private boolean track(String name, boolean holdsNow, boolean inHold) {
        if (holdsNow || inHold) {
            blocking.add(name);
        }
        listHeld |= !holdsNow && inHold;
        return holdsNow;
    }

    public void reset() {
        blockedUntil = Double.NEGATIVE_INFINITY;
        heldReason = null;
        activeNow.clear();
        prevTime = prevTps = prevMap = prevRpm = prevTriggerErrors = Double.NaN;
        runningSince = Double.NaN;
        sawCranking = false;
        java.util.Arrays.fill(customBlockedUntil, Double.NEGATIVE_INFINITY);
        rpmBlockedUntil = mixtureBlockedUntil = Double.NEGATIVE_INFINITY;
        blocking.clear();
    }

    /** Names of the filter-list rows that block the latest sample (or still hold it off). */
    public List<String> blockingFilters() {
        return blocking;
    }

    public ExclusionFilter() {
        reset();
    }

    /** Conditions that are true in the latest sample, without hold-offs; for the condition lights. */
    public Set<Reason> activeConditions() {
        return activeNow;
    }

    /** @return null when the sample may be learned from, else why not (including a hold-off still running) */
    public Reason check(Sample s, AutotuneSettings st, List<Extra> extras) {
        activeNow.clear();
        double t = s.time;
        double dt = Double.isFinite(prevTime) ? t - prevTime : Double.NaN;

        double rpm = s.rpm();
        double lambda = s.lambda();
        double target = s.target();
        double tps = s.get(Roles.Role.TPS);
        double map = s.get(Roles.Role.MAP);

        if (!Double.isFinite(rpm) || !Double.isFinite(s.load())) {
            activeNow.add(Reason.NO_DATA);
        }
        // cranking and the settle time after start
        if (Double.isFinite(rpm)) {
            // the after-start hold only follows cranking we saw, not a session started on a running engine
            if (rpm < st.crankingRpm) {
                activeNow.add(Reason.CRANKING);
                runningSince = Double.NaN;
                sawCranking = true;
            } else if (sawCranking && !Double.isFinite(runningSince)) {
                runningSince = t;
            }
        }
        // a mixture outside the valid range is the filter list's Mixture row
        if (!Double.isFinite(lambda) || lambda <= 0) {
            activeNow.add(Reason.WIDEBAND);
        }
        double errors = s.get(Roles.Role.TRIGGER_ERROR);
        if (Double.isFinite(errors) && Double.isFinite(prevTriggerErrors) && errors != prevTriggerErrors) {
            activeNow.add(Reason.TRIGGER_ERROR);
        }
        prevTriggerErrors = errors;

        // fuel cut; the session adds the wait for the air in the exhaust to pass the sensor
        double dfco = s.get(Roles.Role.DFCO);
        double pw = s.get(Roles.Role.INJECTOR_PW);
        boolean cut = (Double.isFinite(dfco) && dfco > 0.5) || (Double.isFinite(pw) && pw <= 0 && Double.isFinite(rpm) && rpm >= st.crankingRpm);
        if (cut) {
            activeNow.add(Reason.FUEL_CUT);
        }

        double accel = s.get(Roles.Role.ACCEL_ENRICH);
        if (Double.isFinite(accel) && Math.abs(accel) > 1e-6) {
            activeNow.add(Reason.ACCEL_ENRICH);
        }
        double wall = s.get(Roles.Role.WALL_WETTING);
        if (Double.isFinite(wall) && Math.abs(wall) > 0.02) {
            activeNow.add(Reason.WALL_WETTING);
        }

        // transients from rates of change
        if (dt > 0.02 && dt < 1.5) {
            if (rate(tps, prevTps, dt) > st.tpsRateMax || rate(map, prevMap, dt) > st.mapRateMax
                || rate(rpm, prevRpm, dt) > st.rpmRateMax) {
                activeNow.add(Reason.TRANSIENT);
            }
        }

        if (Double.isFinite(tps) && Double.isFinite(rpm) && tps <= st.overrunTpsMax && rpm >= st.overrunRpmMin) {
            activeNow.add(Reason.OVERRUN);
        }

        // the filter list [tag:filter_list]: a row that holds is active; one in its own hold time acts like a hold-off
        blocking.clear();
        boolean listActive = false;
        listHeld = false;
        if (st.rpmFilterEnabled && Double.isFinite(rpm)) {
            boolean out = rpm < st.crankingRpm || rpm > st.rpmMax;
            rpmBlockedUntil = out ? t + st.rpmFilterHold : rpmBlockedUntil;
            listActive |= track("RPM", out, t < rpmBlockedUntil);
        }
        // a fuel cut reads lean by design; the cut has its own wait [tag:fuel_cut_exhaust_wait]
        if (st.mixtureFilterEnabled && Double.isFinite(lambda) && lambda > 0 && !activeNow.contains(Reason.FUEL_CUT)) {
            boolean out = lambda < st.lambdaMin || lambda > st.lambdaMax;
            mixtureBlockedUntil = out ? t + st.mixtureFilterHold : mixtureBlockedUntil;
            listActive |= track("Mixture", out, t < mixtureBlockedUntil);
        }
        for (int i = 0; i < st.customFilters.size() && i < customBlockedUntil.length; i++) {
            CustomFilter f = st.customFilters.get(i);
            if (!f.enabled) {
                continue;
            }
            boolean out = !f.allows(s);
            if (out) {
                customBlockedUntil[i] = t + f.holdSeconds;
            }
            listActive |= track(f.name, out, t < customBlockedUntil[i]);
        }
        if (listActive) {
            activeNow.add(Reason.FILTER);
        }
        if (extras != null) {
            for (Extra e : extras) {
                Reason r = e.check(s);
                if (r != null) {
                    activeNow.add(r);
                }
            }
        }

        prevTime = t;
        prevTps = tps;
        prevMap = map;
        prevRpm = rpm;

        // conditions switched off in Filters neither stop learning nor show as active
        activeNow.removeAll(st.disabledConditions);

        // the first reason in declaration order wins; it is also the one held afterwards
        Reason now = activeNow.isEmpty() ? null : activeNow.iterator().next();
        if (now != null) {
            double hold = st.holdOff(now);
            if (t + hold >= blockedUntil || heldReason == null) {
                blockedUntil = Math.max(blockedUntil, t + hold);
                heldReason = now;
            }
            return now;
        }
        if (Double.isFinite(runningSince) && t - runningSince < st.holdOff(Reason.CRANKING)
            && st.isConditionEnabled(Reason.CRANKING)) {
            return Reason.CRANKING;
        }
        if (t < blockedUntil) {
            return heldReason;
        }
        heldReason = null;
        return listHeld ? Reason.FILTER : null;
    }

    private static double rate(double now, double before, double dt) {
        return Double.isFinite(now) && Double.isFinite(before) ? Math.abs(now - before) / dt : 0;
    }
}
