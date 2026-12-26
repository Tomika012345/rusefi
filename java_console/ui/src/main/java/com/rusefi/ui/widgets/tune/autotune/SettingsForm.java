package com.rusefi.ui.widgets.tune.autotune;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Builds labelled editors for fields of {@link AutotuneSettings} by name, in titled sections.
 * {@link #read(AutotuneSettings)} loads values, {@link #write(AutotuneSettings)} stores them.
 */
final class SettingsForm extends JPanel {
    private interface Binding {
        void read(AutotuneSettings s) throws IllegalAccessException;

        void write(AutotuneSettings s) throws IllegalAccessException;
    }

    private final List<Binding> bindings = new ArrayList<>();
    private JPanel section;
    private final GridBagConstraints gc = new GridBagConstraints();
    private Runnable changed = () -> {
    };

    SettingsForm() {
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
    }

    void onChange(Runnable r) {
        changed = r;
    }

    SettingsForm section(String title) {
        section = new JPanel(new GridBagLayout());
        section.setBorder(BorderFactory.createTitledBorder(title));
        section.setAlignmentX(LEFT_ALIGNMENT);
        add(section);
        gc.gridy = 0;
        return this;
    }

    JPanel currentSection() {
        return section;
    }

    private JLabel row(String label, JComponent editor, String help) {
        gc.gridx = 0;
        gc.anchor = GridBagConstraints.WEST;
        gc.insets = new Insets(2, 6, 2, 10);
        gc.fill = GridBagConstraints.NONE;
        gc.weightx = 0;
        JLabel l = new JLabel(label);
        if (help != null) {
            l.setToolTipText(help);
            editor.setToolTipText(help);
        }
        section.add(l, gc);
        gc.gridx = 1;
        gc.weightx = 1;
        section.add(editor, gc);
        gc.gridy++;
        return l;
    }

    /** Stoichiometric AFR of gasoline: how the tune's AFR display relates to lambda. */
    static final double STOICH = 14.7;
    private static final String LAMBDA = "autotune.lambda";
    private final List<Consumer<Boolean>> unitListeners = new ArrayList<>();

    /**
     * Two lambda limits on one row, "from … to …", shown in λ or in AFR (gasoline scale) as
     * {@link #setAfrDisplay} says; the settings keep lambda either way.
     */
    SettingsForm mixtureRange(String label, String minField, String maxField, String help) {
        Field lo = field(minField);
        Field hi = field(maxField);
        JSpinner from = new JSpinner();
        JSpinner to = new JSpinner();
        JPanel editor = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
        editor.setOpaque(false);
        editor.add(new JLabel("from"));
        editor.add(from);
        editor.add(new JLabel("to"));
        editor.add(to);
        JLabel caption = row(label + " (λ)", editor, help);
        boolean[] afr = {false};
        // the lambda value is kept on each spinner; the shown model is rebuilt from it for the unit
        from.putClientProperty(LAMBDA, 0.6);
        to.putClientProperty(LAMBDA, 1.6);
        Runnable models = () -> {
            double k = afr[0] ? STOICH : 1;
            for (JSpinner sp : new JSpinner[]{from, to}) {
                double lambda = Math.max(0.3, Math.min(3.0, ((Number) sp.getClientProperty(LAMBDA)).doubleValue()));
                sp.setModel(new SpinnerNumberModel(lambda * k, 0.3 * k, 3.0 * k, afr[0] ? 0.1 : 0.01));
                ((JSpinner.DefaultEditor) sp.getEditor()).getTextField().setColumns(6);
                sp.putClientProperty(LAMBDA, lambda);
            }
            caption.setText(label + (afr[0] ? " (AFR)" : " (λ)"));
        };
        for (JSpinner sp : new JSpinner[]{from, to}) {
            sp.addChangeListener(e -> {
                double k = afr[0] ? STOICH : 1;
                sp.putClientProperty(LAMBDA, ((Number) sp.getValue()).doubleValue() / k);
                changed.run();
            });
        }
        models.run();
        unitListeners.add(useAfr -> {
            if (afr[0] != useAfr) {
                afr[0] = useAfr;
                Runnable keep = changed;
                changed = () -> {
                };
                try {
                    models.run();
                } finally {
                    changed = keep;
                }
            }
        });
        bindings.add(new Binding() {
            public void read(AutotuneSettings s) throws IllegalAccessException {
                from.putClientProperty(LAMBDA, lo.getDouble(s));
                to.putClientProperty(LAMBDA, hi.getDouble(s));
                models.run();
            }

            public void write(AutotuneSettings s) throws IllegalAccessException {
                lo.setDouble(s, ((Number) from.getClientProperty(LAMBDA)).doubleValue());
                hi.setDouble(s, ((Number) to.getClientProperty(LAMBDA)).doubleValue());
            }
        });
        return this;
    }

    /** Shows mixture rows in AFR (true) or lambda (false), as the tune does. */
    void setAfrDisplay(boolean afr) {
        for (Consumer<Boolean> l : unitListeners) {
            l.accept(afr);
        }
    }

    SettingsForm number(String label, String field, double min, double max, double step, String help) {
        Field f = field(field);
        boolean isInt = f.getType() == int.class;
        JSpinner sp = new JSpinner(isInt ? new SpinnerNumberModel((int) min, (int) min, (int) max, (int) Math.max(1, step))
            : new SpinnerNumberModel(min, min, max, step));
        ((JSpinner.DefaultEditor) sp.getEditor()).getTextField().setColumns(7);
        sp.addChangeListener(e -> changed.run());
        row(label, sp, help);
        bindings.add(new Binding() {
            public void read(AutotuneSettings s) throws IllegalAccessException {
                double v = isInt ? f.getInt(s) : f.getDouble(s);
                v = Math.max(min, Math.min(max, v));
                sp.setValue(isInt ? (Object) (int) v : (Object) v);
            }

            public void write(AutotuneSettings s) throws IllegalAccessException {
                Number n = (Number) sp.getValue();
                if (isInt) {
                    f.setInt(s, n.intValue());
                } else {
                    f.setDouble(s, n.doubleValue());
                }
            }
        });
        return this;
    }

    /** Two numbers on one row, "from … to …" (double fields). */
    SettingsForm range(String label, String minField, String maxField, double min, double max, double step, String help) {
        Field lo = field(minField);
        Field hi = field(maxField);
        JSpinner from = new JSpinner(new SpinnerNumberModel(min, min, max, step));
        JSpinner to = new JSpinner(new SpinnerNumberModel(max, min, max, step));
        JPanel editor = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
        editor.setOpaque(false);
        editor.add(new JLabel("from"));
        editor.add(from);
        editor.add(new JLabel("to"));
        editor.add(to);
        for (JSpinner sp : new JSpinner[]{from, to}) {
            ((JSpinner.DefaultEditor) sp.getEditor()).getTextField().setColumns(6);
            sp.addChangeListener(e -> changed.run());
        }
        row(label, editor, help);
        bindings.add(new Binding() {
            public void read(AutotuneSettings s) throws IllegalAccessException {
                from.setValue(Math.max(min, Math.min(max, lo.getDouble(s))));
                to.setValue(Math.max(min, Math.min(max, hi.getDouble(s))));
            }

            public void write(AutotuneSettings s) throws IllegalAccessException {
                lo.setDouble(s, ((Number) from.getValue()).doubleValue());
                hi.setDouble(s, ((Number) to.getValue()).doubleValue());
            }
        });
        return this;
    }

    SettingsForm check(String label, String field, String help) {
        Field f = field(field);
        JCheckBox cb = new JCheckBox();
        cb.addActionListener(e -> changed.run());
        row(label, cb, help);
        bindings.add(new Binding() {
            public void read(AutotuneSettings s) throws IllegalAccessException {
                cb.setSelected(f.getBoolean(s));
            }

            public void write(AutotuneSettings s) throws IllegalAccessException {
                f.setBoolean(s, cb.isSelected());
            }
        });
        return this;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    SettingsForm choice(String label, String field, String help) {
        Field f = field(field);
        JComboBox box = new JComboBox(f.getType().getEnumConstants());
        box.addActionListener(e -> changed.run());
        row(label, box, help);
        bindings.add(new Binding() {
            public void read(AutotuneSettings s) throws IllegalAccessException {
                box.setSelectedItem(f.get(s));
            }

            public void write(AutotuneSettings s) throws IllegalAccessException {
                f.set(s, box.getSelectedItem());
            }
        });
        return this;
    }

    SettingsForm component(String label, JComponent c) {
        row(label, c, null);
        return this;
    }

    void read(AutotuneSettings s) {
        Runnable keep = changed;
        changed = () -> {
        };
        try {
            for (Binding b : bindings) {
                b.read(s);
            }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        } finally {
            changed = keep;
        }
    }

    void write(AutotuneSettings s) {
        try {
            for (Binding b : bindings) {
                b.write(s);
            }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Field field(String name) {
        try {
            return AutotuneSettings.class.getField(name);
        } catch (NoSuchFieldException e) {
            throw new IllegalArgumentException(name, e);
        }
    }
}
