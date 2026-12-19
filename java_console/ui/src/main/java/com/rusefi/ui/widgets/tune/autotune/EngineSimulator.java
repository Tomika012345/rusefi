package com.rusefi.ui.widgets.tune.autotune;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * A mock engine for tests and the offline demo. It has a hidden "true" VE; the wideband reads
 * {@code target × ecuVE / trueVE} for the fuel injected one dead time earlier
 * ({@code 0.04 + 9000 / (rpm × MAP)} s), through a 60 ms first-order lag. It drives a scripted
 * route over the table with steady holds, ramps, a shift and decel fuel cuts.
 */
public final class EngineSimulator {
    public interface EcuVe {
        double ve(double rpm, double load);
    }

    public static final String RPM = "RPMValue";
    public static final String MAP = "MAPValue";
    public static final String LAMBDA = "lambdaValue";
    public static final String TPS = "TPSValue";
    public static final String CLT = "coolant";
    public static final String VSS = "vehicleSpeedKph";
    public static final String DFCO = "dfcoActive";
    public static final String PW = "actualLastInjection";
    public static final String VBATT = "VBatt";
    public static final String IAT = "intake";

    public double deadA = 0.04;
    public double deadB = 9000;
    public double lag = 0.06;
    public double noise = 0.002;
    private final double[] rpmAxis;
    private final double[] loadAxis;
    private final double[][] trueVe;
    private final Random random;
    private final Deque<double[]> pipe = new ArrayDeque<>();
    private double sensed = Double.NaN;
    private double time;
    private double rpm = 900;
    private double load = 35;
    private double tps = 2;
    private boolean dfco;
    private double clt = 85;
    private int leg;
    private double legStart;
    private double[][] route;

    public EngineSimulator(double[] rpmAxis, double[] loadAxis, double[][] trueVe, long seed) {
        this.rpmAxis = rpmAxis;
        this.loadAxis = loadAxis;
        this.trueVe = trueVe;
        this.random = new Random(seed);
        route = defaultRoute(rpmAxis, loadAxis, random);
    }

    /** A smooth NA-like VE shape for tests: peak near 4500 rpm, rising with load. */
    public static double[][] naShape(double[] rpmAxis, double[] loadAxis) {
        double[][] ve = new double[loadAxis.length][rpmAxis.length];
        for (int r = 0; r < loadAxis.length; r++) {
            for (int c = 0; c < rpmAxis.length; c++) {
                double x = (rpmAxis[c] - 4500) / 4500;
                ve[r][c] = 85 * (1 - 0.3 * x * x) * (0.75 + 0.25 * Math.min(100, loadAxis[r]) / 100);
            }
        }
        return ve;
    }

    /** Steady holds over most of the drivable table, with transitions; leaves out the top load row. */
    static double[][] defaultRoute(double[] rpmAxis, double[] loadAxis, Random random) {
        java.util.List<double[]> legs = new java.util.ArrayList<>();
        int rows = loadAxis.length, cols = rpmAxis.length;
        for (int r = 0; r < rows - 1; r++) {
            for (int i = 0; i < cols; i++) {
                int c = r % 2 == 0 ? i : cols - 1 - i;
                // {rpm, load, seconds, tps}
                double jr = (random.nextDouble() - 0.5) * 0.4, jl = (random.nextDouble() - 0.5) * 0.4;
                double rr = rpmAxis[c] + jr * (rpmAxis[Math.min(cols - 1, c + 1)] - rpmAxis[Math.max(0, c - 1)]) / 2;
                double ll = loadAxis[r] + jl * (loadAxis[Math.min(rows - 1, r + 1)] - loadAxis[Math.max(0, r - 1)]) / 2;
                legs.add(new double[]{Math.max(rpmAxis[0], rr), Math.max(loadAxis[0], ll), 4, Math.min(100, Math.max(3, ll - 20))});
            }
            // a decel fuel cut between rows
            legs.add(new double[]{3000, loadAxis[0], 1.5, 0, 1});
        }
        return legs.toArray(new double[0][]);
    }

    public void setRoute(double[][] route) {
        this.route = route;
        leg = 0;
        legStart = time;
    }

    /** A fresh scripted route from the current time; the true VE stays. */
    public void newRoute(long seed) {
        setRoute(defaultRoute(rpmAxis, loadAxis, new Random(seed)));
    }

    public double time() {
        return time;
    }

    public boolean routeDone() {
        return leg >= route.length;
    }

    public double trueVe(double rpm, double load) {
        return Grids.interpolate(rpmAxis, loadAxis, trueVe, rpm, load);
    }

    public void setClt(double clt) {
        this.clt = clt;
    }

    /** Advances dt seconds and returns the channel values, as the ECU would report them. */
    public Map<String, Double> step(double dt, EcuVe ecu, double targetLambda) {
        time += dt;
        if (leg < route.length) {
            double[] l = route[leg];
            if (time - legStart >= l[2]) {
                leg++;
                legStart = time;
            }
        }
        double[] goal = leg < route.length ? route[leg] : route[route.length - 1];
        // move towards the leg's point in about 0.6 s
        double k = Math.min(1, dt / 0.3);
        rpm += (goal[0] - rpm) * k;
        load += (goal[1] - load) * k;
        tps += (goal[3] - tps) * k;
        dfco = goal.length > 4 && goal[4] > 0 && time - legStart > 0.3;

        double fuelRatio = dfco ? 0 : ecu.ve(rpm, load) / trueVe(rpm, load);
        pipe.addLast(new double[]{time, fuelRatio});
        double dead = deadA + deadB / (Math.max(1, rpm) * Math.max(1, load));
        double arriving = Double.NaN;
        while (!pipe.isEmpty() && pipe.peekFirst()[0] <= time - dead) {
            arriving = pipe.removeFirst()[1];
        }
        if (Double.isFinite(arriving)) {
            double lambdaIn = arriving <= 0 ? 2.0 : Math.min(2.0, targetLambda / arriving);
            sensed = Double.isFinite(sensed) ? sensed + (lambdaIn - sensed) * Math.min(1, dt / lag) : lambdaIn;
        }
        Map<String, Double> m = new HashMap<>();
        m.put(RPM, rpm);
        m.put(MAP, load);
        m.put(TPS, tps);
        m.put(LAMBDA, Double.isFinite(sensed) ? sensed * (1 + noise * random.nextGaussian()) : Double.NaN);
        m.put(CLT, clt);
        m.put(IAT, 30.0);
        m.put(VSS, rpm / 40);
        m.put(DFCO, dfco ? 1.0 : 0.0);
        m.put(PW, dfco ? 0 : 1 + load / 25);
        m.put(VBATT, 13.8);
        return m;
    }
}
