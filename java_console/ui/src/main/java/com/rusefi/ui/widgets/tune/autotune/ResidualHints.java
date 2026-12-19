package com.rusefi.ui.widgets.tune.autotune;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Looks for patterns in the error that per-cell learning cannot remove, and names the
 * correction that probably causes them. Hints never change anything. The residual of a
 * sample is its factor relative to its cell's own average, so a cell's base error cancels out.
 */
public final class ResidualHints {
    static final int MIN_COUNT = 60;

    static final class Bin {
        double sum;
        int n;

        void add(double v) {
            sum += v;
            n++;
        }

        double mean() {
            return n == 0 ? Double.NaN : sum / n;
        }
    }

    final Bin vbattLow = new Bin(), vbattHigh = new Bin();
    final Bin pwShort = new Bin(), pwNormal = new Bin();
    final Bin cltWarm = new Bin(), cltHot = new Bin();
    final Bin tipIn = new Bin(), liftOff = new Bin();
    // IAT regression
    double iatN, iatSx, iatSy, iatSxx, iatSxy, iatMin = Double.POSITIVE_INFINITY, iatMax = Double.NEGATIVE_INFINITY;

    public void clear() {
        for (Bin b : new Bin[]{vbattLow, vbattHigh, pwShort, pwNormal, cltWarm, cltHot, tipIn, liftOff}) {
            b.sum = 0;
            b.n = 0;
        }
        iatN = iatSx = iatSy = iatSxx = iatSxy = 0;
        iatMin = Double.POSITIVE_INFINITY;
        iatMax = Double.NEGATIVE_INFINITY;
    }

    /** A learned sample (steady, filters passed). */
    void add(Sample s, double factor, VeLearner learner, int r, int c) {
        if (r < 0 || c < 0 || r >= learner.rows || c >= learner.cols || learner.confidence(r, c) < 0.5) {
            return;
        }
        double avg = learner.averageFactor(r, c);
        if (!(avg > 0)) {
            return;
        }
        double e = factor / avg - 1;
        double v = s.get(Roles.Role.VBATT);
        if (Double.isFinite(v)) {
            (v < 12.8 ? vbattLow : v > 13.6 ? vbattHigh : new Bin()).add(e);
        }
        double pw = s.get(Roles.Role.INJECTOR_PW);
        if (Double.isFinite(pw) && pw > 0) {
            (pw < 1.5 ? pwShort : pw >= 2.5 ? pwNormal : new Bin()).add(e);
        }
        double clt = s.get(Roles.Role.CLT);
        if (Double.isFinite(clt)) {
            (clt >= 60 && clt < 80 ? cltWarm : clt >= 80 ? cltHot : new Bin()).add(e);
        }
        double iat = s.get(Roles.Role.IAT);
        if (Double.isFinite(iat)) {
            iatN++;
            iatSx += iat;
            iatSy += e;
            iatSxx += iat * iat;
            iatSxy += iat * e;
            iatMin = Math.min(iatMin, iat);
            iatMax = Math.max(iatMax, iat);
        }
    }

    /** A sample during a throttle transient (not learned from); tip-in when the throttle opened. */
    public void addTransient(double factor, VeLearner learner, int r, int c, boolean tipInEvent) {
        if (r < 0 || c < 0 || r >= learner.rows || c >= learner.cols || learner.confidence(r, c) < 0.5) {
            return;
        }
        double avg = learner.averageFactor(r, c);
        if (avg > 0 && factor > 0) {
            (tipInEvent ? tipIn : liftOff).add(factor / avg - 1);
        }
    }

    public List<String> hints() {
        List<String> out = new ArrayList<>();
        if (vbattLow.n >= MIN_COUNT && vbattHigh.n >= MIN_COUNT) {
            double d = (vbattLow.mean() - vbattHigh.mean()) * 100;
            if (Math.abs(d) > 3) {
                out.add(String.format(Locale.ROOT, "Runs %.1f %% %s at low battery voltage than at high: check injector dead time vs voltage.",
                    Math.abs(d), d > 0 ? "leaner" : "richer"));
            }
        }
        if (pwShort.n >= MIN_COUNT && pwNormal.n >= MIN_COUNT) {
            double d = (pwShort.mean() - pwNormal.mean()) * 100;
            if (Math.abs(d) > 4) {
                out.add(String.format(Locale.ROOT, "Very short injector pulses run %.1f %% %s: check the small pulse correction / injector data.",
                    Math.abs(d), d > 0 ? "lean" : "rich"));
            }
        }
        if (iatN >= MIN_COUNT * 2 && iatMax - iatMin >= 15) {
            double den = iatN * iatSxx - iatSx * iatSx;
            if (den > 0) {
                double slope = (iatN * iatSxy - iatSx * iatSy) / den;
                double over20 = slope * 20 * 100;
                if (Math.abs(over20) > 3) {
                    out.add(String.format(Locale.ROOT, "Mixture moves %.1f %% %s per 20 °C of intake air: check the IAT correction.",
                        Math.abs(over20), over20 > 0 ? "leaner" : "richer"));
                }
            }
        }
        if (cltWarm.n >= MIN_COUNT && cltHot.n >= MIN_COUNT) {
            double d = (cltWarm.mean() - cltHot.mean()) * 100;
            if (Math.abs(d) > 3) {
                out.add(String.format(Locale.ROOT, "At 60–80 °C coolant it runs %.1f %% %s than warm: check warm-up enrichment.",
                    Math.abs(d), d > 0 ? "leaner" : "richer"));
            }
        }
        if (tipIn.n >= MIN_COUNT / 2 && tipIn.mean() * 100 > 5) {
            out.add(String.format(Locale.ROOT, "Lean on tip-in (%.0f %%): more accel enrichment or wall wetting.", tipIn.mean() * 100));
        }
        if (liftOff.n >= MIN_COUNT / 2 && liftOff.mean() * 100 < -5) {
            out.add(String.format(Locale.ROOT, "Rich on lift-off (%.0f %%): check decel enrichment / wall wetting.", -liftOff.mean() * 100));
        }
        return out;
    }
}
