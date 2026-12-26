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
