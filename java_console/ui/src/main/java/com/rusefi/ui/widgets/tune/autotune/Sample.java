package com.rusefi.ui.widgets.tune.autotune;

import java.util.Map;

/**
 * One live frame: the time it was read (seconds) and the channel values, resolved through {@link Roles}.
 * Missing channels read as NaN.
 */
public final class Sample {
    public final double time;
    private final Map<String, Double> values;
    private final Roles roles;
    /** Target lambda at this sample's operating point, filled in by the session */
    double target = Double.NaN;

    public Sample(double time, Map<String, Double> values, Roles roles) {
        this.time = time;
        this.values = values;
        this.roles = roles;
    }

    public double get(Roles.Role role) {
        String channel = roles.get(role);
        if (channel == null) {
            return Double.NaN;
        }
        Double v = values.get(channel);
        if (v == null) {
            return Double.NaN;
        }
        return role == Roles.Role.LAMBDA ? roles.toLambda(v) : v;
    }

    public boolean has(Roles.Role role) {
        return Double.isFinite(get(role));
    }

    /** Role alias or raw channel name; "afr" is lambda × 14.7 when no channel has that name. */
    public double named(String name) {
        if ("afr".equalsIgnoreCase(name) && !values.containsKey(name)) {
            return get(Roles.Role.LAMBDA) * 14.7;
        }
        Roles.Role role = Roles.Role.byAlias(name);
        if (role != null && roles.get(role) != null) {
            return get(role);
        }
        Double v = values.get(name);
        return v == null ? Double.NaN : v;
    }

    /** Whether a filter name reads the wideband: "lambda", "afr", the lambda channel, or an AFR / lambda channel. */
    public boolean isLambda(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        return n.contains("lambda") || n.contains("afr") || name.equals(roles.get(Roles.Role.LAMBDA));
    }

    public double target() {
        return target;
    }

    public void setTarget(double target) {
        this.target = target;
    }

    public double rpm() {
        return get(Roles.Role.RPM);
    }

    public double load() {
        return get(Roles.Role.LOAD);
    }

    public double lambda() {
        return get(Roles.Role.LAMBDA);
    }

    /** Closed-loop correction as a multiplier (1 = none). Missing EGO counts as none. */
    public double egoFactor() {
        double ego = get(Roles.Role.EGO);
        return Double.isFinite(ego) && ego > 0 ? ego / 100 : 1;
    }

    public Map<String, Double> raw() {
        return values;
    }
}
