package com.rusefi.ui.widgets.tune.autotune;

import com.opensr5.ini.VeAnalyzeFilter;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** The Tuning settings, Filters and Mapping tabs. Each edits a copy; Apply hands it back. */
final class SettingsTabs {
    private SettingsTabs() {
    }

    /** Learner options in sections with a kernel preview; one Apply button. Lambda delay has its own window. */
    static final class TuningSettingsTab extends JPanel {
        private final SettingsForm form = new SettingsForm();
        private final JComboBox<AutotuneSettings.Preset> preset = new JComboBox<>(AutotuneSettings.Preset.values());
        private final KernelPreview kernel = new KernelPreview();
        private AutotuneSettings working = new AutotuneSettings();
        private boolean loading;

        TuningSettingsTab(Consumer<AutotuneSettings> apply) {
            super(new BorderLayout(6, 6));
            JPanel top = new JPanel(new FlowLayout(FlowLayout.LEADING));
            top.add(new JLabel("Preset"));
            top.add(preset);
            JButton applyButton = new JButton("Apply");
            top.add(applyButton);
            JLabel note = new JLabel("Changing any learner option switches the preset to Custom.");
            note.setForeground(AutotunePalette.muted());
            top.add(note);
            add(top, BorderLayout.NORTH);

            form.section("Learning")
                .choice("Crediting", "crediting", "Blended: the 4 cells around the point by distance. Nearest: one cell. Centre: only samples near a cell's centre.")
                .choice("Correction", "correction", "Gradual: small steps that grow with confidence. Absolute: jump to the measured value once half confident.")
                .choice("Averaging", "averaging", "How a cell's recent samples are combined")
                .number("Strength", "strength", 0, 1, 0.05, "Scales every correction")
                .number("Samples for full correction", "samplesForFullConfidence", 2, 500, 1, "Corrections grow to full strength over this many weighted samples")
                .number("Hits for full confidence", "hitsForFullConfidence", 2, 2000, 5, "Weighted hits a cell needs before it can count as tuned")
                .check("Weight hits by accuracy", "accuracyWeighting", "Samples close to target count fully, far-off samples count little")
                .number("Full hit up to error %", "hitFullErrorPercent", 0.2, 20, 0.1, null)
                .number("Smallest hit from error %", "hitMinErrorPercent", 0.5, 50, 0.5, null)
                .number("Smallest hit", "hitMinWeight", 0, 1, 0.05, "What a far-off sample still adds, 0..1")
                .number("Seconds between changes of a cell", "cellUpdateInterval", 0.1, 10, 0.1, null)
                .check("Steadiness weighting", "steadinessWeighting", "Samples taken while RPM or load move count less");
            form.section("Authority")
                .number("Max step per change %", "maxStepPercent", 0.1, 50, 0.1, null)
                .number("Max total change from start %", "maxTotalPercent", 0, 100, 1, null)
                .choice("Allowed direction", "direction", "Richer = only more fuel (VE up)")
                .number("Idle region: RPM up to", "idleRpmMax", 0, 4000, 50, null)
                .number("Idle region: load up to", "idleLoadMax", 0, 200, 1, null)
                .number("Idle region max total %", "idleMaxTotalPercent", 0, 100, 1, "0 locks the idle region")
                .number("High load from", "highLoadMin", 0, 400, 1, null)
                .number("High load max total %", "highLoadMaxTotalPercent", 0, 100, 1, null);
            form.section("Smoothing while learning")
                .number("Radius (cells)", "smoothRadiusCells", 0, 4, 1, null)
                .number("Radius in RPM (overrides cells)", "smoothRadiusRpm", 0, 4000, 50, "0 = use cells")
                .number("Radius in load (overrides cells)", "smoothRadiusLoad", 0, 200, 1, "0 = use cells")
                .choice("Kernel", "kernel", null)
                .choice("Falloff", "falloff", null)
                .number("Share passed to neighbours", "spread", 0, 1, 0.05, null)
                .check("Confidence-weighted", "confidenceWeighted", "Trusted neighbours take less of the change")
                .component("Kernel preview", kernel)
                .number("Neighbour difference limit %", "neighbourDiffLimitPercent", 0, 100, 1, "0 = off")
                .number("Max bend %", "maxBendPercent", 0, 100, 1, "0 = off")
                .check("Finishing pass before a burn", "finishingPassBeforeBurn", null);
            form.section("Tuned, auto-lock and drift")
                .number("Tuned band %", "tunedBandPercent", 0.2, 10, 0.1, null)
                .check("Auto-lock tuned cells", "autoLock", null)
                .number("Drift: visits in a row", "driftVisits", 2, 10, 1, null)
                .number("Drift: more than %", "driftPercent", 0.5, 20, 0.5, null)
                .number("Samples per visit", "minVisitSamples", 1, 100, 1, null);
            form.section("Lean alarm")
                .number("Lean by more than %", "leanAlarmPercent", 1, 30, 0.5, null)
                .number("At load from", "leanAlarmLoad", 0, 400, 1, null)
                .number("For seconds", "leanAlarmSeconds", 0, 5, 0.1, null);
            form.section("Autofill rich margins")
                .number("High load %", "autofillRichHighLoadPercent", 0, 30, 0.5, null)
                .number("Overrun %", "autofillRichOverrunPercent", 0, 30, 0.5, null)
                .number("Other extrapolated %", "autofillRichOtherPercent", 0, 30, 0.5, null)
                .number("Idle %", "autofillRichIdlePercent", 0, 30, 0.5, null);

            add(new JScrollPane(form, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER));
            form.onChange(() -> {
                if (loading) {
                    return;
                }
                form.write(working);
                kernel.update(working);
                if (preset.getSelectedItem() != AutotuneSettings.Preset.CUSTOM) {
                    loading = true;
                    preset.setSelectedItem(AutotuneSettings.Preset.CUSTOM);
                    working.preset = AutotuneSettings.Preset.CUSTOM;
                    loading = false;
                }
            });
            preset.addActionListener(e -> {
                if (loading) {
                    return;
                }
                form.write(working);
                working.applyPreset((AutotuneSettings.Preset) preset.getSelectedItem());
                load(working);
            });
            applyButton.addActionListener(e -> {
                form.write(working);
                apply.accept(working.copy());
            });
        }

        private static GridBagConstraints gridRow() {
            GridBagConstraints c = new GridBagConstraints();
            c.gridx = 0;
            c.gridwidth = 2;
            c.anchor = GridBagConstraints.WEST;
            c.insets = new Insets(4, 6, 2, 6);
            c.gridy = 100;
            return c;
        }

        void load(AutotuneSettings s) {
            loading = true;
            working = s.copy();
            preset.setSelectedItem(working.preset);
            form.read(working);
            kernel.update(working);
            loading = false;
        }
    }

    /** Weights a change spreads with, for the current radius, kernel and falloff. */
    static final class KernelPreview extends JComponent {
        private AutotuneSettings s = new AutotuneSettings();

        KernelPreview() {
            setPreferredSize(new Dimension(126, 126));
        }

        void update(AutotuneSettings s) {
            this.s = s.copy();
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0;
            int n = 7, cell = Math.min(getWidth(), getHeight()) / n;
            double[] rpm = {0, 1, 2, 3, 4, 5, 6}, load = {0, 1, 2, 3, 4, 5, 6};
            AutotuneSettings t = s.copy();
            t.confidenceWeighted = false;
            t.neighbourDiffLimitPercent = 0;
            t.maxBendPercent = 0;
            t.maxStepPercent = 100;
            t.maxTotalPercent = 100;
            t.idleMaxTotalPercent = 100;
            t.highLoadMaxTotalPercent = 100;
            t.direction = AutotuneSettings.Direction.BOTH;
            t.correction = AutotuneSettings.Correction.ABSOLUTE;
            t.strength = 1;
            t.samplesForFullConfidence = 1;
            t.hitsForFullConfidence = 1;
            t.cellUpdateInterval = 0;
            t.autoLock = false;
            t.crediting = AutotuneSettings.Crediting.NEAREST;
            VeLearner l = new VeLearner(rpm, load, Grids.filled(n, n, 100), 0, 1000, t);
            l.learn(0, 3, 3, 1.5, 1);
            for (int r = 0; r < n; r++) {
                for (int c = 0; c < n; c++) {
                    double k = (l.value(r, c) - 100) / 50;
                    Color fill = VeGridView.heat(Math.max(0, Math.min(1, k)));
                    g.setColor(fill);
                    g.fillRect(c * cell, (n - 1 - r) * cell, cell - 1, cell - 1);
                    if (k > 0.005) {
                        g.setColor(com.rusefi.ui.widgets.tune.CalibrationColorPalette.foreground(fill));
                        g.setFont(getFont().deriveFont(8f));
                        g.drawString(String.format(Locale.ROOT, "%.0f", k * 100), c * cell + 2, (n - 1 - r) * cell + cell - 4);
                    }
                }
            }
        }
    }

    /**
     * Conditions with their hold-offs and their own thresholds, and the filter list of formulas with a hold time per
     * row [tag:filter_list].
     */
    static final class FiltersTab extends JPanel {
        static final double STOICH = 14.7;
        private final Map<ExclusionFilter.Reason, JSpinner> hold = new java.util.EnumMap<>(ExclusionFilter.Reason.class);
        private final Map<ExclusionFilter.Reason, JCheckBox> enabled = new java.util.EnumMap<>(ExclusionFilter.Reason.class);
        /** Threshold editors by settings field; their tick boxes by the boolean field */
        private final Map<String, JSpinner> limits = new java.util.LinkedHashMap<>();
        private final Map<String, JCheckBox> limitBoxes = new java.util.LinkedHashMap<>();
        private final List<CustomFilter> rows = new ArrayList<>();
        private final FilterModel model = new FilterModel();
        private final JTable table = new JTable(model);
        private final JLabel status = new JLabel(" ");
        private AutotuneSettings working = new AutotuneSettings();
        private Roles roles = new Roles();
        private Set<String> channels = java.util.Collections.emptySet();
        private Map<String, Double> live = java.util.Collections.emptyMap();
        private boolean afr;

        /** A threshold shown after a condition: tick box field (or null), label, value field, unit, limits. */
        private static final class Limit {
            final String box, label, field, unit;
            final double min, max, step;

            Limit(String box, String label, String field, String unit, double min, double max, double step) {
                this.box = box;
                this.label = label;
                this.field = field;
                this.unit = unit;
                this.min = min;
                this.max = max;
                this.step = step;
            }
        }

        private static final Map<ExclusionFilter.Reason, Limit[]> LIMITS = new java.util.EnumMap<>(ExclusionFilter.Reason.class);

        static {
            LIMITS.put(ExclusionFilter.Reason.CRANKING, new Limit[]{
                new Limit(null, "below", "crankingRpm", "rpm", 0, 2000, 10)});
            LIMITS.put(ExclusionFilter.Reason.TRANSIENT, new Limit[]{
                new Limit("tpsRateEnabled", "TPS >", "tpsRateMax", "%/s", 1, 1000, 1),
                new Limit("mapRateEnabled", "MAP >", "mapRateMax", "kPa/s", 1, 2000, 1),
                new Limit("rpmRateEnabled", "RPM >", "rpmRateMax", "rpm/s", 10, 20000, 10)});
            LIMITS.put(ExclusionFilter.Reason.OVERRUN, new Limit[]{
                new Limit("overrunTpsEnabled", "TPS ≤", "overrunTpsMax", "%", 0, 20, 0.5),
                new Limit("overrunRpmEnabled", "RPM ≥", "overrunRpmMin", "rpm", 0, 8000, 50)});
        }

        /** Conditions in groups, one row each: tick box, hold-off, then its own thresholds. */
        private static final Object[][] GROUPS = {
            {"Engine", ExclusionFilter.Reason.CRANKING, ExclusionFilter.Reason.TRIGGER_ERROR,
                ExclusionFilter.Reason.FUEL_CUT, ExclusionFilter.Reason.OVERRUN},
            {"Fuelling", ExclusionFilter.Reason.ACCEL_ENRICH, ExclusionFilter.Reason.WALL_WETTING, ExclusionFilter.Reason.TRANSIENT},
            {"Sensors", ExclusionFilter.Reason.WIDEBAND},
        };

        FiltersTab(Consumer<AutotuneSettings> apply) {
            super(new BorderLayout(6, 6));
            JPanel grid = new JPanel(new GridBagLayout());
            int y = 0;
            GridBagConstraints g = new GridBagConstraints();
            g.anchor = GridBagConstraints.WEST;
            for (String head : new String[]{"", "Hold-off", "Thresholds"}) {
                // column headers
                JLabel l = new JLabel(head);
                l.setFont(l.getFont().deriveFont(Font.ITALIC));
                g.gridx = head.isEmpty() ? 0 : head.equals("Hold-off") ? 1 : 3;
                g.gridy = y;
                g.insets = new Insets(0, 8, 2, 8);
                grid.add(l, g);
            }
            y++;
            for (Object[] group : GROUPS) {
                JLabel header = new JLabel((String) group[0]);
                header.setFont(header.getFont().deriveFont(Font.BOLD));
                g = new GridBagConstraints();
                g.gridx = 0;
                g.gridy = y++;
                g.gridwidth = 4;
                g.anchor = GridBagConstraints.WEST;
                g.insets = new Insets(y == 2 ? 0 : 6, 2, 1, 0);
                grid.add(header, g);
                for (int i = 1; i < group.length; i++) {
                    ExclusionFilter.Reason r = (ExclusionFilter.Reason) group[i];
                    JCheckBox on = new JCheckBox(r.label, true);
                    on.setToolTipText("Unticked: " + r.label.toLowerCase(Locale.ROOT) + " never stops learning");
                    JSpinner sp = spinner(0, 0, 30, 0.1, 3);
                    sp.setToolTipText("Hold-off after " + r.label.toLowerCase(Locale.ROOT) + " clears");
                    enabled.put(r, on);
                    hold.put(r, sp);
                    JPanel thresholds = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
                    List<JComponent> parts = new ArrayList<>();
                    for (Limit lim : LIMITS.getOrDefault(r, new Limit[0])) {
                        JComponent caption;
                        if (lim.box != null) {
                            JCheckBox box = new JCheckBox(lim.label, true);
                            box.setToolTipText("Unticked: this check is left out");
                            limitBoxes.put(lim.box, box);
                            caption = box;
                        } else {
                            caption = new JLabel(lim.label);
                        }
                        JSpinner v = spinner(lim.min, lim.min, lim.max, lim.step, 5);
                        limits.put(lim.field, v);
                        thresholds.add(caption);
                        thresholds.add(v);
                        thresholds.add(new JLabel(lim.unit));
                        thresholds.add(Box.createHorizontalStrut(6));
                        parts.add(caption);
                        parts.add(v);
                        if (lim.box != null) {
                            JCheckBox box = (JCheckBox) caption;
                            box.addActionListener(e -> v.setEnabled(box.isSelected() && on.isSelected()));
                        }
                    }
                    on.addActionListener(e -> refreshEnabled(r));
                    g = new GridBagConstraints();
                    g.gridy = y++;
                    g.anchor = GridBagConstraints.WEST;
                    g.insets = new Insets(0, 8, 0, 4);
                    g.gridx = 0;
                    grid.add(on, g);
                    g.gridx = 1;
                    grid.add(sp, g);
                    g.gridx = 2;
                    g.insets = new Insets(0, 0, 0, 12);
                    grid.add(new JLabel("s"), g);
                    g.gridx = 3;
                    g.weightx = 1;
                    g.insets = new Insets(0, 0, 0, 0);
                    grid.add(thresholds, g);
                }
            }
            JPanel conditions = new JPanel(new BorderLayout());
            conditions.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createTitledBorder("Conditions · ticked ones stop learning, plus a hold-off after they clear"),
                BorderFactory.createEmptyBorder(2, 4, 4, 4)));
            conditions.add(grid, BorderLayout.WEST);

            table.setFillsViewportHeight(true);
            table.setRowHeight(22);
            table.getColumnModel().getColumn(COL_MODE).setCellEditor(
                new DefaultCellEditor(new JComboBox<>(CustomFilter.Mode.values())));
            int[] widths = {34, 110, 250, 110, 60, 120};
            for (int i = 0; i < widths.length; i++) {
                table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
            }
            table.setPreferredScrollableViewportSize(new Dimension(700, table.getRowHeight() * 8));
            JPanel list = new JPanel(new BorderLayout(4, 4));
            list.setBorder(BorderFactory.createTitledBorder(
                "Filter list · each ticked formula, plus its hold time; names: rpm, map, tps, clt, lambda… or the INI's channels"));
            list.add(new JScrollPane(table));
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEADING));
            JButton add = new JButton("Add…");
            JButton remove = new JButton("Remove");
            buttons.add(add);
            buttons.add(remove);
            buttons.add(status);
            list.add(buttons, BorderLayout.SOUTH);
            add.setToolTipText("Add a formula, e.g. clt > 60 or rpm > 1500 && tps < 80");
            remove.setToolTipText("Remove a formula; the INI's rows can only be switched off");
            add.addActionListener(e -> {
                String expr = JOptionPane.showInputDialog(this,
                    "Formula (names: role aliases like rpm, map, tps, clt, iat, lambda, vss, gear, or the INI's channels such as AFRValue)",
                    "tps < 80");
                if (expr == null) {
                    return;
                }
                try {
                    rows.add(CustomFilter.parse(expr, CustomFilter.Mode.REQUIRE, 0));
                    model.fireTableDataChanged();
                    validateRows();
                } catch (IllegalArgumentException ex) {
                    JOptionPane.showMessageDialog(this, ex.getMessage());
                }
            });
            remove.addActionListener(e -> {
                int row = table.getSelectedRow();
                if (row >= 0 && rows.get(row).source == CustomFilter.Source.USER) {
                    rows.remove(row);
                    model.fireTableDataChanged();
                    validateRows();
                }
            });

            JPanel column = new JPanel();
            column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
            for (JComponent c : new JComponent[]{conditions, list}) {
                c.setAlignmentX(LEFT_ALIGNMENT);
                column.add(c);
                column.add(Box.createVerticalStrut(6));
            }
            JPanel top = new JPanel(new BorderLayout());
            top.add(column, BorderLayout.NORTH);
            JScrollPane scroll = new JScrollPane(top, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.getVerticalScrollBar().setUnitIncrement(16);
            add(scroll);
            JButton applyButton = new JButton("Apply");
            JPanel bottom = new JPanel(new FlowLayout(FlowLayout.TRAILING));
            bottom.add(applyButton);
            add(bottom, BorderLayout.SOUTH);
            applyButton.addActionListener(e -> {
                write(working);
                apply.accept(working.copy());
            });
        }

        private static JSpinner spinner(double value, double min, double max, double step, int columns) {
            JSpinner sp = new JSpinner(new SpinnerNumberModel(value, min, max, step));
            ((JSpinner.DefaultEditor) sp.getEditor()).getTextField().setColumns(columns);
            // compact: a few digits and the arrows, so a condition and its thresholds fit one row
            Dimension d = sp.getPreferredSize();
            sp.setPreferredSize(new Dimension(columns * 11 + 26, d.height));
            return sp;
        }

        /** A condition's hold-off and thresholds follow its tick box; a threshold also follows its own. */
        private void refreshEnabled(ExclusionFilter.Reason r) {
            boolean on = enabled.get(r).isSelected();
            hold.get(r).setEnabled(on);
            for (Limit lim : LIMITS.getOrDefault(r, new Limit[0])) {
                JCheckBox box = lim.box == null ? null : limitBoxes.get(lim.box);
                if (box != null) {
                    box.setEnabled(on);
                }
                limits.get(lim.field).setEnabled(on && (box == null || box.isSelected()));
            }
        }

        private static java.lang.reflect.Field field(String name) {
            try {
                return AutotuneSettings.class.getField(name);
            } catch (NoSuchFieldException e) {
                throw new IllegalStateException(e);
            }
        }

        /** The condition switches, thresholds and the filter list into s. */
        void write(AutotuneSettings s) {
            if (table.isEditing()) {
                table.getCellEditor().stopCellEditing();
            }
            for (Map.Entry<ExclusionFilter.Reason, JSpinner> en : hold.entrySet()) {
                s.holdOffSeconds.put(en.getKey(), ((Number) en.getValue().getValue()).doubleValue());
            }
            s.disabledConditions.clear();
            for (Map.Entry<ExclusionFilter.Reason, JCheckBox> en : enabled.entrySet()) {
                if (!en.getValue().isSelected()) {
                    s.disabledConditions.add(en.getKey());
                }
            }
            try {
                for (Map.Entry<String, JSpinner> en : limits.entrySet()) {
                    field(en.getKey()).setDouble(s, ((Number) en.getValue().getValue()).doubleValue());
                }
                for (Map.Entry<String, JCheckBox> en : limitBoxes.entrySet()) {
                    field(en.getKey()).setBoolean(s, en.getValue().isSelected());
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
            s.customFilters.clear();
            for (CustomFilter f : rows) {
                s.customFilters.add(f.copy());
            }
            s.syncIniOverrides();
        }

        /** The INI's AFR channel, used by the Mixture formula when the tune shows AFR */
        static final String AFR_CHANNEL = "AFRValue";

        /**
         * Shows mixture formulas in AFR (true) or lambda: the Mixture row is rewritten in that unit, on the INI's
         * AFRValue channel (or the "afr" name, lambda × 14.7, without one).
         */
        void setAfrDisplay(boolean afr) {
            this.afr = afr;
            String afrName = channels.contains(AFR_CHANNEL) ? AFR_CHANNEL : "afr";
            for (int i = 0; i < rows.size(); i++) {
                CustomFilter f = rows.get(i);
                if (f.source != CustomFilter.Source.USER || !"Mixture".equals(f.name)) {
                    continue;
                }
                if (afr && f.onlyUses("lambda")) {
                    rows.set(i, f.convert(afrName, STOICH, 1));
                } else if (afr && !afrName.equals("afr") && f.onlyUses("afr")) {
                    rows.set(i, f.convert(afrName, 1, 1));
                } else if (!afr && (f.onlyUses("afr") || f.onlyUses(AFR_CHANNEL))) {
                    rows.set(i, f.convert("lambda", 1 / STOICH, 2));
                }
            }
            model.fireTableDataChanged();
        }

        void writeForTests(AutotuneSettings s) {
            write(s);
        }

        JTable tableForTests() {
            return table;
        }

        Map<String, JCheckBox> limitBoxesForTests() {
            return limitBoxes;
        }

        void live(Map<String, Double> frame) {
            live = frame == null ? java.util.Collections.emptyMap() : frame;
            if (model.getRowCount() > 0) {
                model.fireTableRowsUpdated(0, model.getRowCount() - 1);
            }
        }

        void load(AutotuneSettings s, Roles roles, Set<String> channels) {
            working = s.copy();
            this.roles = roles;
            this.channels = channels;
            for (Map.Entry<ExclusionFilter.Reason, JSpinner> en : hold.entrySet()) {
                en.getValue().setValue(working.holdOff(en.getKey()));
                enabled.get(en.getKey()).setSelected(working.isConditionEnabled(en.getKey()));
            }
            try {
                for (Map.Entry<String, JSpinner> en : limits.entrySet()) {
                    SpinnerNumberModel m = (SpinnerNumberModel) en.getValue().getModel();
                    double v = field(en.getKey()).getDouble(working);
                    en.getValue().setValue(Math.max(((Number) m.getMinimum()).doubleValue(),
                        Math.min(((Number) m.getMaximum()).doubleValue(), v)));
                }
                for (Map.Entry<String, JCheckBox> en : limitBoxes.entrySet()) {
                    en.getValue().setSelected(field(en.getKey()).getBoolean(working));
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
            for (ExclusionFilter.Reason r : enabled.keySet()) {
                refreshEnabled(r);
            }
            rows.clear();
            // the formulas in their order; the INI's rows after the RPM and Mixture rows
            for (CustomFilter f : working.customFilters) {
                rows.add(f.copy());
            }
            setAfrDisplay(afr);
            validateRows();
        }

        private void validateRows() {
            StringBuilder sb = new StringBuilder();
            for (CustomFilter f : rows) {
                if (f.source != CustomFilter.Source.USER) {
                    continue;
                }
                List<String> unknown = f.unknownNames(roles, channels);
                if (!unknown.isEmpty()) {
                    sb.append(f.name).append(": unknown ").append(String.join(", ", unknown)).append("  ");
                }
            }
            status.setText(sb.length() == 0 ? "All names found in the INI" : sb.toString());
            status.setForeground(sb.length() == 0 ? new Color(0x2e7d32) : new Color(0xc62828)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        }

        private void error(String text) {
            status.setText(text);
            status.setForeground(new Color(0xc62828)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        }

        static final int COL_ON = 0, COL_NAME = 1, COL_FORMULA = 2, COL_MODE = 3, COL_HOLD = 4, COL_LIVE = 5;

        private String liveText(CustomFilter f) {
            if (live.isEmpty()) {
                return "";
            }
            Sample s = new Sample(0, live, roles);
            double v = f.firstValue(s);
            String value = !Double.isFinite(v) ? "no data" : Math.abs(v) >= 100 ? String.format(Locale.ROOT, "%.0f", v)
                : String.format(Locale.ROOT, "%.2f", v);
            return value + "  " + (f.allows(s) ? "Pass" : "Blocked");
        }

        private final class FilterModel extends AbstractTableModel {
            final String[] cols = {"On", "Filter", "Formula", "Mode", "Hold (s)", "Live"};

            public int getRowCount() {
                return rows.size();
            }

            public int getColumnCount() {
                return cols.length;
            }

            public String getColumnName(int c) {
                return cols[c];
            }

            public Class<?> getColumnClass(int c) {
                return c == COL_ON ? Boolean.class : c == COL_HOLD ? Double.class : Object.class;
            }

            public boolean isCellEditable(int r, int c) {
                CustomFilter f = rows.get(r);
                boolean user = f.source == CustomFilter.Source.USER;
                switch (c) {
                    case COL_ON:
                    case COL_HOLD:
                        return true;
                    case COL_FORMULA:
                        return user || f.valueEditable;
                    case COL_MODE:
                        return user;
                    default:
                        return false;
                }
            }

            public Object getValueAt(int r, int c) {
                CustomFilter f = rows.get(r);
                switch (c) {
                    case COL_ON: return f.enabled;
                    case COL_NAME: return f.name.equals(f.expression) ? "" : f.name;
                    case COL_FORMULA: return f.expression;
                    case COL_MODE: return f.mode;
                    case COL_HOLD: return f.holdSeconds;
                    default: return liveText(f);
                }
            }

            public void setValueAt(Object v, int r, int c) {
                CustomFilter f = rows.get(r);
                try {
                    switch (c) {
                        case COL_ON:
                            f.enabled = (Boolean) v;
                            break;
                        case COL_HOLD:
                            rows.set(r, f.withHold(Math.max(0, Math.min(30, ((Number) v).doubleValue()))));
                            break;
                        case COL_MODE:
                            rows.set(r, renamed(f, CustomFilter.parse(f.expression, (CustomFilter.Mode) v, f.holdSeconds)));
                            break;
                        case COL_FORMULA:
                            rows.set(r, formula(f, String.valueOf(v)));
                            break;
                        default:
                    }
                    validateRows();
                } catch (IllegalArgumentException ex) {
                    error(ex.getMessage());
                }
            }
        }

        /** n with f's on/off and name (a user formula without a name of its own is named by its text). */
        private static CustomFilter renamed(CustomFilter f, CustomFilter n) {
            n.enabled = f.enabled;
            n.name = f.name.equals(f.expression) ? n.expression : f.name;
            return n;
        }

        private static final java.util.regex.Pattern NUMBER = java.util.regex.Pattern.compile("-?[0-9]+(?:\\.[0-9]+)?");

        /** User rows take a whole formula; the INI's rows a new value (their channel and operator stay). */
        private static CustomFilter formula(CustomFilter f, String text) {
            if (f.source == CustomFilter.Source.USER) {
                return renamed(f, CustomFilter.parse(text, f.mode, f.holdSeconds));
            }
            java.util.regex.Matcher m = NUMBER.matcher(text);
            Double last = null;
            while (m.find()) {
                last = Double.parseDouble(m.group());
            }
            if (last == null) {
                throw new IllegalArgumentException("Type the new value, e.g. 70");
            }
            return f.withValue(last);
        }
    }

    /** Roles to channels; editable, saved as a profile per firmware signature. */
    static final class MappingTab extends JPanel {
        private final RoleModel model = new RoleModel();
        private final JCheckBox afr = new JCheckBox("Lambda channel reports AFR (divide by 14.7)");
        private Roles roles = new Roles();
        private Map<String, Double> live = java.util.Collections.emptyMap();
        private final JComboBox<String> channelEditor = new JComboBox<>();

        MappingTab(Consumer<Roles> apply) {
            super(new BorderLayout(6, 6));
            JTable table = new JTable(model);
            channelEditor.setEditable(true);
            table.getColumnModel().getColumn(1).setCellEditor(new DefaultCellEditor(channelEditor));
            table.setRowHeight(22);
            add(new JScrollPane(table));
            JPanel bottom = new JPanel(new FlowLayout(FlowLayout.LEADING));
            bottom.add(afr);
            JButton applyButton = new JButton("Apply and save for this firmware");
            bottom.add(applyButton);
            JLabel note = new JLabel("Required: rpm, load, lambda (target comes from the target table). Optional roles enable more filters.");
            note.setForeground(AutotunePalette.muted());
            bottom.add(note);
            add(bottom, BorderLayout.SOUTH);
            applyButton.addActionListener(e -> {
                if (table.isEditing()) {
                    table.getCellEditor().stopCellEditing();
                }
                roles.setLambdaAfr(afr.isSelected(), 14.7);
                apply.accept(roles);
            });
        }

        void load(Roles roles, Set<String> channels) {
            this.roles = roles;
            afr.setSelected(roles.isLambdaAfr());
            channelEditor.removeAllItems();
            channelEditor.addItem("");
            for (String c : new java.util.TreeSet<>(channels)) {
                channelEditor.addItem(c);
            }
            model.fireTableDataChanged();
        }

        void live(Map<String, Double> frame) {
            live = frame;
            model.fireTableRowsUpdated(0, Math.max(0, model.getRowCount() - 1));
        }

        private final class RoleModel extends AbstractTableModel {
            final String[] cols = {"Role", "Channel", "Required", "Live value"};

            public int getRowCount() {
                return Roles.Role.values().length;
            }

            public int getColumnCount() {
                return cols.length;
            }

            public String getColumnName(int c) {
                return cols[c];
            }

            public boolean isCellEditable(int r, int c) {
                return c == 1;
            }

            public Object getValueAt(int r, int c) {
                Roles.Role role = Roles.Role.values()[r];
                String ch = roles.get(role);
                switch (c) {
                    case 0: return role.alias;
                    case 1: return ch == null ? "" : ch;
                    case 2: return role.required ? "yes" : "";
                    default:
                        Double v = ch == null ? null : live.get(ch);
                        return v == null || !Double.isFinite(v) ? "" : String.format(Locale.ROOT, "%.3f", v);
                }
            }

            public void setValueAt(Object v, int r, int c) {
                roles.set(Roles.Role.values()[r], v == null ? null : v.toString());
            }
        }
    }
}
