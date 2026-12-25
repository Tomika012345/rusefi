package com.rusefi.ui.widgets.tune.autotune;

/**
 * How late the wideband sees a fuel change: dead time plus a first-order sensor lag.
 * The dead time comes from {@code a + b / (rpm × load)} or, when accepted, from a measured
 * table on the VE grid. {@link History} pairs each lambda reading with the operating point
 * from one delay earlier.
 */
public final class LambdaDelay {
    private final double[] rpmAxis;
    private final double[] loadAxis;
    /** Accepted measured dead time in seconds [load][rpm]; null = formula */
    private double[][] table;
    private String source;
    private double a;
    private double b;
    private double lag;

    public LambdaDelay(double[] rpmAxis, double[] loadAxis, AutotuneSettings s) {
        this.rpmAxis = rpmAxis;
        this.loadAxis = loadAxis;
        configure(s);
    }

    public void configure(AutotuneSettings s) {
        a = s.delayA;
        b = s.delayB;
        lag = s.delayLag;
    }

    public void acceptTable(double[][] deadTime, double measuredLag) {
        acceptTable(deadTime, measuredLag, "Measured table");
    }

    /** @param source where the table came from, as the delay window names it */
    public void acceptTable(double[][] deadTime, double measuredLag, String source) {
        this.source = deadTime == null ? null : source;
        table = deadTime == null ? null : Grids.copy(deadTime);
        if (Double.isFinite(measuredLag) && measuredLag > 0) {
            lag = measuredLag;
        }
    }

    public void resetToGeneric(AutotuneSettings s) {
        table = null;
        source = null;
        configure(s);
    }

    public double[][] table() {
        return table;
    }

    /** Where the table in use came from, or "Generic formula". */
    public String source() {
        return table == null ? "Generic formula" : source == null ? "Measured table" : source;
    }

    public boolean usesTable() {
        return table != null;
    }

    public double formulaDeadTime(double rpm, double load) {
        double product = Math.max(1, rpm) * Math.max(1, load);
        return a + b / product;
    }

    public double deadTime(double rpm, double load) {
        if (table != null && Double.isFinite(rpm) && Double.isFinite(load)) {
            return Grids.interpolate(rpmAxis, loadAxis, table, rpm, load);
        }
        return formulaDeadTime(rpm, load);
    }

    public double lag() {
        return lag;
    }

    /** Dead time plus the lag's time constant: when most of a step has reached the sensor. */
    public double totalDelay(double rpm, double load) {
        return deadTime(rpm, load) + lag;
    }

    /** Ring buffer of recent operating points. */
    public static final class History {
        private final double[] time;
        private final double[] rpm;
        private final double[] load;
        private int head;
        private int size;

        public History(int capacity) {
            time = new double[capacity];
            rpm = new double[capacity];
            load = new double[capacity];
        }

        public void clear() {
            head = size = 0;
        }

        public void add(double t, double r, double l) {
            time[head] = t;
            rpm[head] = r;
            load[head] = l;
            head = (head + 1) % time.length;
            size = Math.min(size + 1, time.length);
        }

        /** Interpolated operating point at time t, or null when t is outside the buffer. */
        public double[] at(double t) {
            if (size == 0) {
                return null;
            }
            int newest = (head - 1 + time.length) % time.length;
            if (t > time[newest] + 1e-9) {
                return null;
            }
            for (int i = 0; i < size - 1; i++) {
                int hi = (newest - i + time.length) % time.length;
                int lo = (hi - 1 + time.length) % time.length;
                if (time[lo] <= t && t <= time[hi]) {
                    double span = time[hi] - time[lo];
                    double f = span <= 0 ? 1 : (t - time[lo]) / span;
                    return new double[]{rpm[lo] + (rpm[hi] - rpm[lo]) * f, load[lo] + (load[hi] - load[lo]) * f};
                }
            }
            if (size == 1 && Math.abs(time[newest] - t) < 1e-9) {
                return new double[]{rpm[newest], load[newest]};
            }
            return null;
        }
    }

    /**
     * Where the engine was when the fuel now seen by the wideband was injected:
     * two fixed-point iterations so the delay is taken at the earlier point.
     */
    public double[] pairedPoint(History h, double now, double rpm, double load) {
        double d = totalDelay(rpm, load);
        double[] p = h.at(now - d);
        if (p == null) {
            return null;
        }
        d = totalDelay(p[0], p[1]);
        double[] q = h.at(now - d);
        return q == null ? p : q;
    }
}
