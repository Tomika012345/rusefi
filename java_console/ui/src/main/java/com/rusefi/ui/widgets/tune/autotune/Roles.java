package com.rusefi.ui.widgets.tune.autotune;

import java.util.Collection;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * Maps what the autotuner needs (a role) to an output channel of the loaded INI.
 * Required roles come from the VE analysis map and the VE table axes; optional roles are found
 * among known rusEFI channel names and can be changed by hand on the Mapping tab.
 * An optional role without a channel simply disables the checks that need it.
 */
public final class Roles {
    public enum Role {
        RPM("rpm", true),
        LOAD("load", true),
        LAMBDA("lambda", true),
        EGO("ego", false, "egoCorrectionForVeAnalyze"),
        TPS("tps", false, "TPSValue", "throttlePedalPosition"),
        MAP("map", false, "MAPValue"),
        CLT("clt", false, "coolant", "CLTValue", "coolantTemperature"),
        IAT("iat", false, "intake", "IATValue", "intakeTemperature"),
        VSS("vss", false, "vehicleSpeedKph", "VSS"),
        GEAR("gear", false, "detectedGear"),
        VBATT("vbatt", false, "VBatt"),
        INJECTOR_PW("injector_pw", false, "actualLastInjection"),
        STFT("stft", false, "fuelPidCorrection1", "stft"),
        LTFT("ltft", false, "ltftCorrection1", "ltft"),
        DFCO("dfco", false, "dfcoActive"),
        LAUNCH("launch", false, "isLaunchCondition"),
        TRIGGER_ERROR("trigger_error", false, "totalTriggerErrorCounter"),
        ACCEL_ENRICH("accel", false, "tpsAccelFuel"),
        WALL_WETTING("wall_wetting", false, "wallFuelCorrectionValue");

        public final String alias;
        public final boolean required;
        final String[] candidates;

        Role(String alias, boolean required, String... candidates) {
            this.alias = alias;
            this.required = required;
            this.candidates = candidates;
        }

        static Role byAlias(String name) {
            for (Role r : values()) {
                if (r.alias.equalsIgnoreCase(name) || r.name().equalsIgnoreCase(name)) {
                    return r;
                }
            }
            return null;
        }
    }

    private final Map<Role, String> channels = new EnumMap<>(Role.class);
    /** Channel reports AFR instead of lambda: divided by {@link #stoich} */
    private boolean lambdaIsAfr;
    private double stoich = 14.7;

    public Roles() {
    }

    /** Auto-maps the optional roles from the available channel names. */
    public static Roles auto(String rpm, String load, String lambda, String ego, Collection<String> available) {
        Roles r = new Roles();
        r.set(Role.RPM, rpm);
        r.set(Role.LOAD, load);
        r.set(Role.LAMBDA, lambda);
        r.set(Role.EGO, ego);
        for (Role role : Role.values()) {
            if (r.channels.containsKey(role)) {
                continue;
            }
            for (String candidate : role.candidates) {
                if (available.contains(candidate)) {
                    r.set(role, candidate);
                    break;
                }
            }
        }
        if (lambda != null && lambda.toLowerCase(Locale.ROOT).contains("afr")) {
            r.lambdaIsAfr = true;
        }
        return r;
    }

    public void set(Role role, String channel) {
        if (channel == null || channel.trim().isEmpty()) {
            channels.remove(role);
        } else {
            channels.put(role, channel.trim());
        }
    }

    public String get(Role role) {
        return channels.get(role);
    }

    public Map<Role, String> all() {
        return channels;
    }

    /** Role alias, role name or null; raw channel names are resolved by {@link Sample#named}. */
    public String channelFor(String name) {
        Role role = Role.byAlias(name);
        return role == null ? null : channels.get(role);
    }

    public boolean isLambdaAfr() {
        return lambdaIsAfr;
    }

    public void setLambdaAfr(boolean afr, double stoich) {
        this.lambdaIsAfr = afr;
        this.stoich = stoich;
    }

    double toLambda(double value) {
        return lambdaIsAfr ? value / stoich : value;
    }

    /** Required roles that have no channel; the learner cannot start while any is missing. */
    public String missingRequired() {
        StringBuilder sb = new StringBuilder();
        for (Role r : Role.values()) {
            if (r.required && !channels.containsKey(r)) {
                sb.append(sb.length() == 0 ? "" : ", ").append(r.alias);
            }
        }
        return sb.toString();
    }
}
