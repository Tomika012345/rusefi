package com.rusefi.ui.widgets.tune.autotune;

/** Small helpers for [row = load][column = rpm] tables with ascending axes. */
public final class Grids {
    private Grids() {
    }

    public static double[][] copy(double[][] g) {
        double[][] c = new double[g.length][];
        for (int i = 0; i < g.length; i++) {
            c[i] = g[i].clone();
        }
        return c;
    }

    public static double[][] filled(int rows, int cols, double v) {
        double[][] g = new double[rows][cols];
        for (double[] row : g) {
            java.util.Arrays.fill(row, v);
        }
        return g;
    }

    /** Fractional index of v on an ascending axis, clamped to [0, n-1]; NaN for NaN. */
    public static double position(double[] axis, double v) {
        if (!Double.isFinite(v)) {
            return Double.NaN;
        }
        int n = axis.length;
        if (v <= axis[0]) {
            return 0;
        }
        if (v >= axis[n - 1]) {
            return n - 1;
        }
        for (int i = 0; i < n - 1; i++) {
            if (v <= axis[i + 1]) {
                double span = axis[i + 1] - axis[i];
                return i + (span <= 0 ? 0 : (v - axis[i]) / span);
            }
        }
        return n - 1;
    }

    /** Bilinear interpolation, clamped at the edges. */
    public static double interpolate(double[] xAxis, double[] yAxis, double[][] z, double x, double y) {
        double px = position(xAxis, x);
        double py = position(yAxis, y);
        return at(z, px, py);
    }

    public static double at(double[][] z, double px, double py) {
        int c0 = (int) Math.floor(px);
        int r0 = (int) Math.floor(py);
        int c1 = Math.min(c0 + 1, z[0].length - 1);
        int r1 = Math.min(r0 + 1, z.length - 1);
        double fx = px - c0;
        double fy = py - r0;
        double top = z[r0][c0] * (1 - fx) + z[r0][c1] * fx;
        double bottom = z[r1][c0] * (1 - fx) + z[r1][c1] * fx;
        return top * (1 - fy) + bottom * fy;
    }
}
