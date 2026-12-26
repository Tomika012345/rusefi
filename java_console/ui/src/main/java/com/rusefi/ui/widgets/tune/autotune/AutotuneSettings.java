package com.rusefi.ui.widgets.tune.autotune;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * All learner, filter and lambda delay options. Plain mutable fields so the settings tab can
 * bind to them and sessions can save them. {@link #copy()} gives the learner a stable snapshot.
 */
public final class AutotuneSettings {
    public enum Preset {
        SAFE_FIRST_DRIVE("Safe first drive"),
        ROUGH_IN("Rough-in"),
        REFINE("Refine"),
        MAINTAIN("Maintain"),
        CUSTOM("Custom");

        public final String label;

        Preset(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public enum Crediting {BLENDED, NEAREST, CENTRE}

    public enum Correction {GRADUAL, ABSOLUTE}

    public enum Averaging {MEAN, MEDIAN, TRIMMED}

    public enum Direction {BOTH, RICHER, LEANER}

    public enum Kernel {CROSS, SQUARE, ROUND}

    public enum Falloff {LINEAR, GAUSSIAN, FLAT}

    public enum TuneMode {VE, LAMBDA_DELAY, BOTH}

    public Preset preset = Preset.SAFE_FIRST_DRIVE;
    public TuneMode tuneMode = TuneMode.VE;

    // learner
    public Crediting crediting = Crediting.BLENDED;
    public Correction correction = Correction.GRADUAL;
    public Averaging averaging = Averaging.TRIMMED;
    /** 0..1, scales the per-cell gain */
    public double strength = 0.5;
    /** Weighted samples before corrections run at full gain (confidence comes from weighted hits) */
    public double samplesForFullConfidence = 20;
    /** Accuracy-weighted hits a cell needs before it counts as fully confident [tag:weighted_hits] */
    public double hitsForFullConfidence = 80;
    /** Samples count fully as hits only when close to target; far-off samples add little */
    public boolean accuracyWeighting = true;
    /** Error % up to which a sample is a full hit */
    public double hitFullErrorPercent = 3;
    /** Error % from which a sample adds only the smallest hit */
    public double hitMinErrorPercent = 12;
    /** Hit a sample adds at or beyond hitMinErrorPercent, 0..1 */
    public double hitMinWeight = 0.1;
    /** Smallest blended credit a cell accepts */
    public double minCredit = 0.05;
    /** Seconds between two changes of the same cell */
    public double cellUpdateInterval = 1.0;

    // authority
    /** Largest change of one update, % */
    public double maxStepPercent = 2;
    /** Largest change from the session's original value, % */
    public double maxTotalPercent = 15;
    public Direction direction = Direction.RICHER;
    public double idleRpmMax = 1100;
    public double idleLoadMax = 45;
    /** Total change limit inside the idle region, %; 0 = locked */
    public double idleMaxTotalPercent = 10;
    public double highLoadMin = 85;
    /** Total change limit at high load, % */
    public double highLoadMaxTotalPercent = 15;

    // smoothing while learning
    public int smoothRadiusCells = 1;
    /** When above zero, the radius is given in RPM and load units instead of cells */
    public double smoothRadiusRpm = 0;
    public double smoothRadiusLoad = 0;
    public Kernel kernel = Kernel.CROSS;
    public Falloff falloff = Falloff.LINEAR;
    /** Share of a cell's change passed to its direct neighbour, before falloff and confidence */
    public double spread = 0.5;
    public boolean confidenceWeighted = true;
    /** Largest difference between a changing cell and its trusted neighbours, %; 0 = off */
    public double neighbourDiffLimitPercent = 20;
    /** Largest second difference along an axis relative to the cell, %; 0 = off */
    public double maxBendPercent = 15;
    public boolean finishingPassBeforeBurn = true;

    // tuned / lock / drift
    /** A cell is tuned once fully confident and its average error is within this band, % */
    public double tunedBandPercent = 2;
    public boolean autoLock = true;
    public int driftVisits = 3;
    public double driftPercent = 4;
    public int minVisitSamples = 5;

    // lean alarm
    public double leanAlarmPercent = 6;
    public double leanAlarmLoad = 70;
    public double leanAlarmSeconds = 0.5;

    // exclusion filter
    /** Below this RPM: cranking (the Cranking / after start condition) */
    public double crankingRpm = 400;
    /** The INI filters' on/off, value and hold, by name: the INI rows are rebuilt from the INI on open */
    public final java.util.Map<String, double[]> iniFilterOverrides = new java.util.LinkedHashMap<>();
    // transient: any ticked rate above its limit; overrun: every ticked check holds (none ticked: never)
    public boolean tpsRateEnabled = true;
    public double tpsRateMax = 40;      // %/s
    public boolean mapRateEnabled = true;
    public double mapRateMax = 60;      // kPa/s
    public boolean rpmRateEnabled = true;
    public double rpmRateMax = 1000;    // rpm/s
    public boolean overrunTpsEnabled = true;
    public double overrunTpsMax = 1;
    public boolean overrunRpmEnabled = true;
    public double overrunRpmMin = 1500;
    /** 2: the RPM and mixture limits are formulas in the filter list */
    public int filterListVersion = FILTER_LIST_VERSION;
    static final int FILTER_LIST_VERSION = 2;
    public final Map<ExclusionFilter.Reason, Double> holdOffSeconds = new EnumMap<>(ExclusionFilter.Reason.class);
    /** The filter list [tag:filter_list]: the RPM and Mixture formulas, the INI's filters, then the user's own */
    public final List<CustomFilter> customFilters = new ArrayList<>();

    /** Remembers the INI rows' state, so it survives the next open of the INI. */
    public void syncIniOverrides() {
        for (CustomFilter f : customFilters) {
            if (f.source == CustomFilter.Source.INI) {
                iniFilterOverrides.put(f.name, new double[]{f.enabled ? 1 : 0, f.value(), f.holdSeconds});
            }
        }
    }
    /** Conditions switched off in Filters: they never stop learning and start no hold-off. */
    public final java.util.EnumSet<ExclusionFilter.Reason> disabledConditions = java.util.EnumSet.noneOf(ExclusionFilter.Reason.class);
    /** Steadiness weighting: samples taken while RPM/load move get less weight */
    public boolean steadinessWeighting = true;

    // lambda delay
    public double delayA = 0.030;
    public double delayB = 7400;
    public double delayLag = 0.080;
    public boolean useMeasuredDelayTable = false;
    public boolean stepEnrich = true;
    public boolean stepLean = false;
    public boolean stepFuelCut = true;
    public double stepEnrichPercent = 8;
    public double stepLeanPercent = 5;
    public double stepLeanLoadMax = 60;
    public double stepLeanLambdaWindowPercent = 6;
    public int testsPerCell = 3;
    /** The delay table is filled once tested cells, their neighbours and the cells between them cover this share, %. */
    public double delayFillCoveragePercent = 75;
    public double delaySteadySeconds = 0.8;

    // autofill
    /** Seconds between Autofill auto-updates, while auto-update runs */
    public int autofillAutoUpdateSeconds = 120;
    public double autofillRichHighLoadPercent = 8;
    public double autofillRichOverrunPercent = 0;
    public double autofillRichOtherPercent = 3;
    public double autofillRichIdlePercent = 0;

    public AutotuneSettings() {
        for (ExclusionFilter.Reason reason : ExclusionFilter.Reason.values()) {
            holdOffSeconds.put(reason, reason.defaultHoldOff);
        }
        customFilters.add(rpmFilter(400, 9000));
        customFilters.add(mixtureFilter(0.6, 1.6));
    }

    /** The default RPM row: learn only between two RPMs. */
    static CustomFilter rpmFilter(double from, double to) {
        CustomFilter c = CustomFilter.parse("rpm >= " + CustomFilter.number(from) + " && rpm <= " + CustomFilter.number(to),
            CustomFilter.Mode.REQUIRE, 0.5);
        c.name = "RPM";
        return c;
    }

    /** The default Mixture row: learn only between two lambdas. */
    static CustomFilter mixtureFilter(double from, double to) {
        CustomFilter c = CustomFilter.parse("lambda >= " + CustomFilter.number(from) + " && lambda <= " + CustomFilter.number(to),
            CustomFilter.Mode.REQUIRE, 0.5);
        c.name = "Mixture";
        return c;
    }

    public static AutotuneSettings of(Preset preset) {
        AutotuneSettings s = new AutotuneSettings();
        s.applyPreset(preset);
        return s;
    }

    /** Presets only touch learner and authority options; filters and delay settings stay. */
    public void applyPreset(Preset p) {
        preset = p;
        switch (p) {
            case SAFE_FIRST_DRIVE:
                correction = Correction.GRADUAL;
                crediting = Crediting.BLENDED;
                strength = 0.5;
                direction = Direction.RICHER;
                maxTotalPercent = 15;
                maxStepPercent = 2;
                smoothRadiusCells = 1;
                spread = 0.4;
                break;
            case ROUGH_IN:
                correction = Correction.ABSOLUTE;
                crediting = Crediting.BLENDED;
                strength = 1.0;
                direction = Direction.BOTH;
                maxTotalPercent = 50;
                maxStepPercent = 10;
                idleMaxTotalPercent = 30;
                highLoadMaxTotalPercent = 30;
                smoothRadiusCells = 2;
                spread = 0.7;
                kernel = Kernel.ROUND;
                falloff = Falloff.GAUSSIAN;
                break;
            case REFINE:
                correction = Correction.GRADUAL;
                crediting = Crediting.BLENDED;
                strength = 0.6;
                direction = Direction.BOTH;
                maxTotalPercent = 25;
                maxStepPercent = 3;
                smoothRadiusCells = 1;
                spread = 0.4;
                break;
            case MAINTAIN:
                correction = Correction.GRADUAL;
                crediting = Crediting.CENTRE;
                strength = 0.4;
                direction = Direction.BOTH;
                maxTotalPercent = 10;
                maxStepPercent = 1;
                smoothRadiusCells = 0;
                break;
            case CUSTOM:
                break;
        }
    }

    public boolean isConditionEnabled(ExclusionFilter.Reason reason) {
        return !disabledConditions.contains(reason);
    }

    public double holdOff(ExclusionFilter.Reason reason) {
        return holdOffSeconds.getOrDefault(reason, reason.defaultHoldOff);
    }

    public AutotuneSettings copy() {
        AutotuneSettings c = new AutotuneSettings();
        SettingsStore.copyFields(this, c);
        c.holdOffSeconds.clear();
        c.holdOffSeconds.putAll(holdOffSeconds);
        c.disabledConditions.clear();
        c.disabledConditions.addAll(disabledConditions);
        c.iniFilterOverrides.clear();
        for (java.util.Map.Entry<String, double[]> e : iniFilterOverrides.entrySet()) {
            c.iniFilterOverrides.put(e.getKey(), e.getValue().clone());
        }
        c.customFilters.clear();
        for (CustomFilter f : customFilters) {
            c.customFilters.add(f.copy());
        }
        return c;
    }
}
