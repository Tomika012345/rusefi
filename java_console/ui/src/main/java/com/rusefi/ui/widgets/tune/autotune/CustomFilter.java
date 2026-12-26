package com.rusefi.ui.widgets.tune.autotune;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A user filter such as {@code clt > 60} or {@code rpm > 1500 && tps < 80}.
 * REQUIRE: learning only while the expression holds. BLOCK: no learning while it holds.
 * Names are role aliases ({@link Roles.Role#alias}) or raw output channel names.
 * After the condition fails, learning stays blocked for {@link #holdSeconds}.
 */
public final class CustomFilter {
    public enum Mode {
        REQUIRE("Learn only when"), BLOCK("Stop when");

        private final String label;

        Mode(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** USER: typed in the filter list; INI: one of the INI's VeAnalyze filters, rebuilt from the INI on open */
    public enum Source {USER, INI}

    private static final Pattern TERM = Pattern.compile("\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*(<=|>=|==|!=|<|>|=|&)\\s*(-?[0-9]+(?:\\.[0-9]+)?)\\s*");

    static final class Term {
        final String name;
        final String op;
        final double value;

        Term(String name, String op, double value) {
            this.name = name;
            this.op = op;
            this.value = value;
        }

        boolean test(double v) {
            if (!Double.isFinite(v)) {
                return false;
            }
            switch (op) {
                case "<": return v < value;
                case ">": return v > value;
                case "<=": return v <= value;
                case ">=": return v >= value;
                case "=":
                case "==": return v == value;
                case "!=": return v != value;
                case "&": return ((long) v & (long) value) != 0;
                default: return false;
            }
        }
    }

    public final String expression;
    public final Mode mode;
    public final double holdSeconds;
    public boolean enabled = true;
    /** Shown in the filter list; the expression for user filters */
    public String name;
    public Source source = Source.USER;
    /** INI filters: whether the INI lets the user change the value */
    public boolean valueEditable = true;
    final List<Term> terms;

    private CustomFilter(String expression, Mode mode, double holdSeconds, List<Term> terms) {
        this.expression = expression;
        this.mode = mode;
        this.holdSeconds = holdSeconds;
        this.terms = terms;
        this.name = expression;
    }

    /** @throws IllegalArgumentException with a readable message when the expression cannot be parsed */
    public static CustomFilter parse(String expression, Mode mode, double holdSeconds) {
        if (expression == null || expression.trim().isEmpty()) {
            throw new IllegalArgumentException("Empty filter");
        }
        List<Term> terms = new ArrayList<>();
        for (String part : expression.split("&&")) {
            Matcher m = TERM.matcher(part);
            if (!m.matches()) {
                throw new IllegalArgumentException("Cannot read '" + part.trim() + "'; use e.g. clt > 60");
            }
            terms.add(new Term(m.group(1), m.group(2), Double.parseDouble(m.group(3))));
        }
        return new CustomFilter(expression.trim(), mode, Math.max(0, holdSeconds), Collections.unmodifiableList(terms));
    }

    CustomFilter copy() {
        CustomFilter c = new CustomFilter(expression, mode, holdSeconds, terms);
        c.enabled = enabled;
        c.name = name;
        c.source = source;
        c.valueEditable = valueEditable;
        return c;
    }

    /** The same filter with another hold time. */
    public CustomFilter withHold(double seconds) {
        CustomFilter c = parse(expression, mode, seconds);
        c.enabled = enabled;
        c.name = name;
        c.source = source;
        c.valueEditable = valueEditable;
        return c;
    }

    /**
     * One of the INI's VeAnalyze filters, {@code channel op value}: no learning while it holds
     * (a channel the ECU does not report never blocks).
     */
    public static CustomFilter ini(String name, String channel, String op, double value, boolean editable, double hold) {
        CustomFilter c = parse(channel + " " + op.trim() + " " + number(value), Mode.BLOCK, hold);
        c.name = name;
        c.source = Source.INI;
        c.valueEditable = editable;
        return c;
    }

    /** An INI filter with a new value (same channel and operator). */
    public CustomFilter withValue(double value) {
        Term t = terms.get(0);
        CustomFilter c = ini(name, t.name, t.op, value, valueEditable, holdSeconds);
        c.enabled = enabled;
        return c;
    }

    /** Whether any term reads the wideband (see {@link Sample#isLambda}). */
    boolean readsLambda(Sample s) {
        for (Term t : terms) {
            if (s.isLambda(t.name)) {
                return true;
            }
        }
        return false;
    }

    /** The value of the first term's name in this sample, for the live column. */
    double firstValue(Sample s) {
        return s.named(terms.get(0).name);
    }

    /** True when every term uses this name. */
    boolean onlyUses(String name) {
        for (Term t : terms) {
            if (!t.name.equalsIgnoreCase(name)) {
                return false;
            }
        }
        return true;
    }

    /** The same formula with every term's name and value converted (lambda ↔ AFR). */
    CustomFilter convert(String newName, double factor, int decimals) {
        StringBuilder sb = new StringBuilder();
        for (Term t : terms) {
            if (sb.length() > 0) {
                sb.append(" && ");
            }
            double v = Math.round(t.value * factor * Math.pow(10, decimals)) / Math.pow(10, decimals);
            sb.append(newName).append(' ').append(t.op).append(' ').append(number(v));
        }
        CustomFilter c = parse(sb.toString(), mode, holdSeconds);
        c.enabled = enabled;
        c.name = name;
        c.source = source;
        return c;
    }

    public double value() {
        return terms.get(0).value;
    }

    static String number(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
    }

    /** Names that are neither a known role nor one of the channels; empty when the filter can run. */
    public List<String> unknownNames(Roles roles, Set<String> channels) {
        List<String> unknown = new ArrayList<>();
        for (Term t : terms) {
            boolean afr = "afr".equalsIgnoreCase(t.name) && roles.get(Roles.Role.LAMBDA) != null;
            if (!afr && roles.channelFor(t.name) == null && !channels.contains(t.name)) {
                unknown.add(t.name);
            }
        }
        return unknown;
    }

    /** True when this sample may be used, ignoring hold time. Missing data blocks a REQUIRE filter. */
    boolean allows(Sample s) {
        boolean holds = true;
        for (Term t : terms) {
            holds &= t.test(s.named(t.name));
        }
        return mode == Mode.REQUIRE ? holds : !holds;
    }

    @Override
    public String toString() {
        return (mode == Mode.REQUIRE ? "require " : "block ") + expression
            + (holdSeconds > 0 ? String.format(Locale.ROOT, " (hold %.1f s)", holdSeconds) : "");
    }
}
