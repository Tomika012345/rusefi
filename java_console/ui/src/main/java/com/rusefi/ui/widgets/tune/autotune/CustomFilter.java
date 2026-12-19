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
    public enum Mode {REQUIRE, BLOCK}

    private static final Pattern TERM = Pattern.compile("\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*(<=|>=|==|!=|<|>|=)\\s*(-?[0-9]+(?:\\.[0-9]+)?)\\s*");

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
                default: return false;
            }
        }
    }

    public final String expression;
    public final Mode mode;
    public final double holdSeconds;
    public boolean enabled = true;
    final List<Term> terms;

    private CustomFilter(String expression, Mode mode, double holdSeconds, List<Term> terms) {
        this.expression = expression;
        this.mode = mode;
        this.holdSeconds = holdSeconds;
        this.terms = terms;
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
        return c;
    }

    /** Names that are neither a known role nor one of the channels; empty when the filter can run. */
    public List<String> unknownNames(Roles roles, Set<String> channels) {
        List<String> unknown = new ArrayList<>();
        for (Term t : terms) {
            if (roles.channelFor(t.name) == null && !channels.contains(t.name)) {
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
