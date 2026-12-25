package com.rusefi.ui.widgets.tune.autotune;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Lambda dead time from the engine and exhaust layout, for the delay presets and the delay calculator.
 * <p>
 * dead time = sensor + engine cycles + travel from the exhaust valve to the sensor. Fuel injected now leaves
 * the cylinder about {@link #cycles} engine cycles (two crank turns each) later. The gas then crosses the
 * primary pipe at one cylinder's flow, any turbine housing and the pipe to the sensor at the flow of the
 * cylinders that feed it. Flow is displacement × rpm / 120 × 0.85 VE × load / 100 (load as absolute kPa),
 * expanded by the exhaust temperature, which rises with load. Travel is scaled by {@link #PULSE_FACTOR}:
 * exhaust leaves in fast blowdown pulses, not as the average flow. The sensor term is the sensor, its
 * controller and the link to the ECU and the console.
 * <p>
 * These are estimates to start from; the delay tuner measures the real engine.
 */
public final class DelayModel {
    /** Which cylinders' exhaust passes the sensor. */
    public enum Feed {
        ALL("All cylinders"), BANK("One bank (half the cylinders)"), ONE("One cylinder");
        final String label;

        Feed(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** The wideband's own timing: dead time (s) and first-order lag (s). */
    public enum Sensor {
        ANALOG("Wideband controller, analog output to the ECU", 0.040, 0.070),
        CAN("Wideband controller over CAN", 0.050, 0.080),
        FILTERED("Slow or heavily filtered controller", 0.080, 0.150);
        final String label;
        final double dead;
        final double lag;

        Sensor(String label, double dead, double lag) {
            this.label = label;
            this.dead = dead;
            this.lag = lag;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    static final double PULSE_FACTOR = 0.7;
    static final double MIN_DEAD = 0.02;
    static final double MAX_DEAD = 1.5;

    public double displacementLiters = 2.0;
    public int cylinders = 4;
    public Feed feed = Feed.ALL;
    /** Exhaust valve to collector, m */
    public double primaryLength = 0.35;
    /** Primary inner diameter, mm */
    public double primaryDiameter = 38;
    /** Collector (or turbine outlet) to the sensor, m */
    public double pipeLength = 0.30;
    /** Pipe inner diameter up to the sensor, mm */
    public double pipeDiameter = 50;
    /** Turbine housing volume before the sensor, litres; 0 without a turbo before the sensor */
    public double turbineVolume = 0;
    public Sensor sensor = Sensor.CAN;
    /** Engine cycles from the injection to the exhaust valve */
    public double cycles = 1.25;
    /** Exhaust temperature at light load and at full load, °C */
    public double egtLight = 400;
    public double egtFull = 800;

    public DelayModel copy() {
        DelayModel m = new DelayModel();
        m.displacementLiters = displacementLiters;
        m.cylinders = cylinders;
        m.feed = feed;
        m.primaryLength = primaryLength;
        m.primaryDiameter = primaryDiameter;
        m.pipeLength = pipeLength;
        m.pipeDiameter = pipeDiameter;
        m.turbineVolume = turbineVolume;
        m.sensor = sensor;
        m.cycles = cycles;
        m.egtLight = egtLight;
        m.egtFull = egtFull;
        return m;
    }

    int feedingCylinders() {
        switch (feed) {
            case ONE:
                return 1;
            case BANK:
                return Math.max(1, cylinders / 2);
            default:
                return Math.max(1, cylinders);
        }
    }

    /** Dead time in seconds at this rpm and load (absolute kPa). */
    public double deadTime(double rpm, double load) {
        double r = Math.max(300, rpm);
        double loadShare = Math.max(0.1, load / 100);
        double egtK = 273 + egtLight + (egtFull - egtLight) * Math.min(1.5, loadShare);
        double engineFlow = displacementLiters / 1000 * r / 120 * 0.85 * loadShare * egtK / 300; // m³/s
        double primaryFlow = engineFlow / Math.max(1, cylinders);
        double pipeFlow = engineFlow * feedingCylinders() / Math.max(1, cylinders);
        double travel = primaryLength * area(primaryDiameter) / primaryFlow
            + turbineVolume / 1000 / pipeFlow
            + pipeLength * area(pipeDiameter) / pipeFlow;
        double dead = sensor.dead + cycles * 120 / r + PULSE_FACTOR * travel;
        return Math.max(MIN_DEAD, Math.min(MAX_DEAD, dead));
    }

    public double lag() {
        return sensor.lag;
    }

    public double[][] table(double[] rpmAxis, double[] loadAxis) {
        double[][] t = new double[loadAxis.length][rpmAxis.length];
        for (int r = 0; r < loadAxis.length; r++) {
            for (int c = 0; c < rpmAxis.length; c++) {
                t[r][c] = deadTime(rpmAxis[c], loadAxis[r]);
            }
        }
        return t;
    }

    private static double area(double diameterMm) {
        double d = Math.max(5, diameterMm) / 1000;
        return Math.PI * d * d / 4;
    }

    public String describe() {
        return String.format(Locale.ROOT, "%.1f L %d cyl, %s, header %.0f cm Ø%.0f, pipe %.0f cm Ø%.0f%s",
            displacementLiters, cylinders, feed.label.toLowerCase(Locale.ROOT), primaryLength * 100, primaryDiameter,
            pipeLength * 100, pipeDiameter, turbineVolume > 0 ? String.format(Locale.ROOT, ", turbine %.1f L", turbineVolume) : "");
    }

    /** A typical layout; its pipe sizes follow the engine's cylinder size. */
    public static final class Preset {
        public final String name;
        public final String description;
        private final Feed feed;
        private final double primaryLength;
        private final double primaryDiameter;
        private final double pipeLength;
        private final double pipeDiameter;
        /** Turbine volume per litre of displacement */
        private final double turbinePerLitre;
        private final double egtLight;
        private final double egtFull;

        Preset(String name, String description, Feed feed, double primaryLength, double primaryDiameter,
               double pipeLength, double pipeDiameter, double turbinePerLitre, double egtLight, double egtFull) {
            this.name = name;
            this.description = description;
            this.feed = feed;
            this.primaryLength = primaryLength;
            this.primaryDiameter = primaryDiameter;
            this.pipeLength = pipeLength;
            this.pipeDiameter = pipeDiameter;
            this.turbinePerLitre = turbinePerLitre;
            this.egtLight = egtLight;
            this.egtFull = egtFull;
        }

        /** The layout on this engine: diameters scale with the square root of the cylinder size (500 cc = as listed). */
        public DelayModel model(double displacementLiters, int cylinders, Sensor sensor) {
            DelayModel m = new DelayModel();
            m.displacementLiters = displacementLiters;
            m.cylinders = Math.max(1, cylinders);
            m.feed = feed == Feed.BANK && m.cylinders < 6 ? Feed.ALL : feed;
            double scale = Math.max(0.6, Math.min(1.8, Math.sqrt(displacementLiters * 1000 / m.cylinders / 500)));
            m.primaryLength = primaryLength;
            m.primaryDiameter = primaryDiameter * scale;
            m.pipeLength = pipeLength;
            m.pipeDiameter = pipeDiameter * Math.max(1, Math.sqrt(m.feedingCylinders() / 4.0)) * scale;
            m.turbineVolume = turbinePerLitre * displacementLiters;
            m.egtLight = egtLight;
            m.egtFull = egtFull;
            m.sensor = sensor;
            return m;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private static final List<Preset> PRESETS;

    static {
        List<Preset> p = new ArrayList<>();
        p.add(new Preset("Stock car, sensor in the downpipe",
            "Cast or tubular stock manifold, the wideband in the OEM pre-cat bung about a foot after the collector. "
                + "V engines: one bank per sensor.",
            Feed.BANK, 0.35, 38, 0.30, 50, 0, 400, 800));
        p.add(new Preset("Stock car, close-coupled sensor",
            "Sensor in the manifold collector or right after it (many modern engines with a close-coupled cat).",
            Feed.BANK, 0.22, 36, 0.08, 50, 0, 420, 820));
        p.add(new Preset("Race car, sensor at the collector joint",
            "Long-tube headers, the wideband just after the primaries merge.",
            Feed.BANK, 0.80, 42, 0.10, 57, 0, 400, 820));
        p.add(new Preset("Race car, sensor far down the exhaust",
            "Long-tube headers and the wideband a metre or more down the system, e.g. a clamp-on bung near the tail.",
            Feed.ALL, 0.80, 42, 1.20, 63, 0, 400, 820));
        p.add(new Preset("Harley / V-twin, sensor in the head pipe",
            "One sensor per cylinder, close to the head. Big cylinders at low rpm: long delays near idle, "
                + "and open pipes can read lean there from air drawn back in.",
            Feed.ONE, 0.25, 45, 0, 45, 0, 380, 760));
        p.add(new Preset("Motorcycle inline-4, sensor at the collector",
            "4-2-1 or 4-1 header with the sensor just after the merge.",
            Feed.ALL, 0.50, 32, 0.15, 50, 0, 420, 840));
        p.add(new Preset("Turbo, sensor in the downpipe",
            "Turbo manifold, the wideband after the turbine in the downpipe (the usual turbo location).",
            Feed.ALL, 0.30, 38, 0.30, 70, 0.25, 450, 900));
        p.add(new Preset("Open exhaust turbo, short dump pipe",
            "Turbo with a short open dump or screamer pipe, the sensor right after the turbine. Short delays at load, "
                + "but at idle and light load air drawn back into the open pipe can read lean.",
            Feed.ALL, 0.30, 38, 0.12, 70, 0.25, 450, 900));
        p.add(new Preset("Single cylinder (kart, pit bike)",
            "One cylinder, sensor in the head pipe.",
            Feed.ONE, 0.35, 30, 0, 30, 0, 400, 800));
        PRESETS = Collections.unmodifiableList(p);
    }

    public static List<Preset> presets() {
        return PRESETS;
    }
}
