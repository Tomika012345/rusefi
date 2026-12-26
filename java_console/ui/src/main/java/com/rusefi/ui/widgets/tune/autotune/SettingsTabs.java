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
                    g.setColor(VeGridView.heat(Math.max(0, Math.min(1, k))));
                    g.fillRect(c * cell, (n - 1 - r) * cell, cell - 1, cell - 1);
                    if (k > 0.005) {
                        g.setColor(new Color(0x37474f)); // [tag:fixed_color] status/data colour with the same meaning in every theme
                        g.setFont(getFont().deriveFont(8f));
                        g.drawString(String.format(Locale.ROOT, "%.0f", k * 100), c * cell + 2, (n - 1 - r) * cell + cell - 4);
                    }
                }
            }
        }
    }

    /** Hold-offs, thresholds, custom filters and the INI's own VeAnalyze filters. */
    static final class FiltersTab extends JPanel {
        private final SettingsForm form = new SettingsForm();
        private final Map<ExclusionFilter.Reason, JSpinner> hold = new java.util.EnumMap<>(ExclusionFilter.Reason.class);
        private final Map<ExclusionFilter.Reason, JCheckBox> enabled = new java.util.EnumMap<>(ExclusionFilter.Reason.class);
        private final List<CustomFilter> custom = new ArrayList<>();
        private final CustomModel customModel = new CustomModel();
        private final JLabel customStatus = new JLabel(" ");
        private final JPanel iniPanel = new JPanel(new GridLayout(0, 4, 10, 2));
        private AutotuneSettings working = new AutotuneSettings();
        private Roles roles = new Roles();
        private Set<String> channels = java.util.Collections.emptySet();

        /** Conditions in groups, shown in two columns: engine on the left, the rest on the right. */
        private static final Object[][] GROUPS = {
            {"Engine", ExclusionFilter.Reason.CRANKING, ExclusionFilter.Reason.RPM_HIGH, ExclusionFilter.Reason.TRIGGER_ERROR,
                ExclusionFilter.Reason.LAUNCH, ExclusionFilter.Reason.FUEL_CUT, ExclusionFilter.Reason.OVERRUN},
            {"Fuelling", ExclusionFilter.Reason.ACCEL_ENRICH, ExclusionFilter.Reason.WALL_WETTING, ExclusionFilter.Reason.TRANSIENT},
            {"Mixture", ExclusionFilter.Reason.WIDEBAND, ExclusionFilter.Reason.LAMBDA_RANGE},
            {"Filters", ExclusionFilter.Reason.CUSTOM, ExclusionFilter.Reason.INI_FILTER},
        };

        FiltersTab(Consumer<AutotuneSettings> apply) {
            super(new BorderLayout(6, 6));
            JPanel left = new JPanel(new GridBagLayout());
            JPanel right = new JPanel(new GridBagLayout());
            int[] leftRow = {0}, rightRow = {0};
            for (Object[] group : GROUPS) {
                boolean engine = "Engine".equals(group[0]);
                JPanel col = engine ? left : right;
                int[] row = engine ? leftRow : rightRow;
                GridBagConstraints g = new GridBagConstraints();
                g.gridy = row[0]++;
                g.gridx = 0;
                g.gridwidth = 3;
                g.anchor = GridBagConstraints.WEST;
                g.insets = new Insets(g.gridy == 0 ? 0 : 8, 2, 2, 0);
                JLabel header = new JLabel((String) group[0]);
                header.setFont(header.getFont().deriveFont(Font.BOLD));
                col.add(header, g);
                for (int i = 1; i < group.length; i++) {
                    ExclusionFilter.Reason r = (ExclusionFilter.Reason) group[i];
                    JCheckBox on = new JCheckBox(r.label, true);
                    on.setToolTipText("Unticked: " + r.label.toLowerCase(java.util.Locale.ROOT) + " never stops learning");
                    JSpinner sp = new JSpinner(new SpinnerNumberModel(0.0, 0.0, 30.0, 0.1));
                    ((JSpinner.DefaultEditor) sp.getEditor()).getTextField().setColumns(3);
                    sp.setToolTipText("Hold-off after " + r.label.toLowerCase(java.util.Locale.ROOT) + " clears");
                    on.addActionListener(e -> sp.setEnabled(on.isSelected()));
                    enabled.put(r, on);
                    hold.put(r, sp);
                    GridBagConstraints c = new GridBagConstraints();
                    c.gridy = row[0]++;
                    c.anchor = GridBagConstraints.WEST;
                    c.insets = new Insets(1, 8, 1, 4);
                    c.gridx = 0;
                    c.weightx = 1;
                    col.add(on, c);
                    c.weightx = 0;
                    c.gridx = 1;
                    col.add(sp, c);
                    c.gridx = 2;
                    c.insets = new Insets(1, 0, 1, 2);
                    col.add(new JLabel("s"), c);
                }
            }
            for (JPanel col : new JPanel[]{left, right}) {
                // pushes the rows to the top of each column
                GridBagConstraints fill = new GridBagConstraints();
                fill.gridy = 99;
                fill.weighty = 1;
                col.add(Box.createGlue(), fill);
            }
            JPanel conditions = new JPanel(new GridLayout(1, 2, 24, 0));
            conditions.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createTitledBorder("Conditions · ticked ones stop learning, plus a hold-off after they clear"),
                BorderFactory.createEmptyBorder(2, 4, 4, 4)));
            conditions.add(left);
            conditions.add(right);

            form.section("Thresholds")
                .range("RPM", "crankingRpm", "rpmMax", 0, 20000, 50,
                    "Below: cranking; above: RPM above range")
                .mixtureRange("Valid mixture", "lambdaMin", "lambdaMax",
                    "Below: wideband not ready; above: mixture out of range")
                .number("TPS change max %/s", "tpsRateMax", 1, 1000, 1, "Faster: transient")
                .number("MAP change max kPa/s", "mapRateMax", 1, 2000, 1, "Faster: transient")
                .number("RPM change max rpm/s", "rpmRateMax", 10, 20000, 10, "Faster: transient")
                .number("Overrun: TPS at most %", "overrunTpsMax", 0, 20, 0.5, null)
                .number("Overrun: RPM from", "overrunRpmMin", 0, 8000, 50, null);

            JTable table = new JTable(customModel);
            table.setFillsViewportHeight(true);
            table.getColumnModel().getColumn(1).setCellEditor(new DefaultCellEditor(new JComboBox<>(CustomFilter.Mode.values())));
            JPanel customPanel = new JPanel(new BorderLayout(4, 4));
            customPanel.setBorder(BorderFactory.createTitledBorder("Custom filters (e.g. clt > 60, rpm > 1500 && tps < 80)"));
            customPanel.add(new JScrollPane(table));
            JPanel customButtons = new JPanel(new FlowLayout(FlowLayout.LEADING));
            JButton add = new JButton("Add");
            JButton remove = new JButton("Remove");
            customButtons.add(add);
            customButtons.add(remove);
            customButtons.add(customStatus);
            customPanel.add(customButtons, BorderLayout.SOUTH);
            add.addActionListener(e -> {
                String expr = JOptionPane.showInputDialog(this, "Expression (names: role aliases like clt, rpm, tps, map, iat, vss, gear, or channel names)", "clt > 60");
                if (expr == null) {
                    return;
                }
                try {
                    custom.add(CustomFilter.parse(expr, CustomFilter.Mode.REQUIRE, 0));
                    customModel.fireTableDataChanged();
                    validateCustom();
                } catch (IllegalArgumentException ex) {
                    JOptionPane.showMessageDialog(this, ex.getMessage());
                }
            });
            remove.addActionListener(e -> {
                int row = table.getSelectedRow();
                if (row >= 0) {
                    custom.remove(row);
                    customModel.fireTableDataChanged();
                    validateCustom();
                }
            });
            iniPanel.setBorder(BorderFactory.createTitledBorder("INI VeAnalyze filters"));
            iniPanel.setVisible(false); // shown when the INI has filters of its own
            table.setPreferredScrollableViewportSize(new Dimension(400, table.getRowHeight() * 4));
            JPanel column = new JPanel();
            column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
            for (JComponent c : new JComponent[]{conditions, form, customPanel, iniPanel}) {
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
                form.write(working);
                for (Map.Entry<ExclusionFilter.Reason, JSpinner> en : hold.entrySet()) {
                    working.holdOffSeconds.put(en.getKey(), ((Number) en.getValue().getValue()).doubleValue());
                }
                working.disabledConditions.clear();
                for (Map.Entry<ExclusionFilter.Reason, JCheckBox> en : enabled.entrySet()) {
                    if (!en.getValue().isSelected()) {
                        working.disabledConditions.add(en.getKey());
                    }
                }
                working.customFilters.clear();
                for (CustomFilter f : custom) {
                    working.customFilters.add(f.copy());
                }
                apply.accept(working.copy());
            });
        }

        JPanel iniPanel() {
            return iniPanel;
        }

        void setAfrDisplay(boolean afr) {
            form.setAfrDisplay(afr);
        }

        void writeForTests(AutotuneSettings s) {
            form.write(s);
        }

        void load(AutotuneSettings s, Roles roles, Set<String> channels) {
            working = s.copy();
            this.roles = roles;
            this.channels = channels;
            form.read(working);
            for (Map.Entry<ExclusionFilter.Reason, JSpinner> en : hold.entrySet()) {
                en.getValue().setValue(working.holdOff(en.getKey()));
                boolean on = working.isConditionEnabled(en.getKey());
                enabled.get(en.getKey()).setSelected(on);
                en.getValue().setEnabled(on);
            }
            custom.clear();
            for (CustomFilter f : working.customFilters) {
                custom.add(f.copy());
            }
            customModel.fireTableDataChanged();
            validateCustom();
        }

        private void validateCustom() {
            StringBuilder sb = new StringBuilder();
            for (CustomFilter f : custom) {
                List<String> unknown = f.unknownNames(roles, channels);
                if (!unknown.isEmpty()) {
                    sb.append(f.expression).append(": unknown ").append(String.join(", ", unknown)).append("  ");
                }
            }
            customStatus.setText(sb.length() == 0 ? "All names found in the INI" : sb.toString());
            customStatus.setForeground(sb.length() == 0 ? new Color(0x2e7d32) : new Color(0xc62828)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        }

        private final class CustomModel extends AbstractTableModel {
            final String[] cols = {"Expression", "Mode", "Hold (s)", "On"};

            public int getRowCount() {
                return custom.size();
            }

            public int getColumnCount() {
                return cols.length;
            }

            public String getColumnName(int c) {
                return cols[c];
            }

            public Class<?> getColumnClass(int c) {
                return c == 3 ? Boolean.class : c == 2 ? Double.class : Object.class;
            }

            public boolean isCellEditable(int r, int c) {
                return true;
            }

            public Object getValueAt(int r, int c) {
                CustomFilter f = custom.get(r);
                switch (c) {
                    case 0: return f.expression;
                    case 1: return f.mode;
                    case 2: return f.holdSeconds;
                    default: return f.enabled;
                }
            }

            public void setValueAt(Object v, int r, int c) {
                CustomFilter f = custom.get(r);
                try {
                    CustomFilter n;
                    switch (c) {
                        case 0: n = CustomFilter.parse(String.valueOf(v), f.mode, f.holdSeconds); break;
                        case 1: n = CustomFilter.parse(f.expression, (CustomFilter.Mode) v, f.holdSeconds); break;
                        case 2: n = CustomFilter.parse(f.expression, f.mode, ((Number) v).doubleValue()); break;
                        default: f.enabled = (Boolean) v; return;
                    }
                    n.enabled = f.enabled;
                    custom.set(r, n);
                    validateCustom();
                } catch (IllegalArgumentException ex) {
                    customStatus.setText(ex.getMessage());
                    customStatus.setForeground(new Color(0xc62828)); // [tag:fixed_color] status/data colour with the same meaning in every theme
                }
            }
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

    /** Shows an INI VeAnalyze filter row with its limit and live state; used by the pane. */
    static JSpinner iniFilterRow(JPanel panel, VeAnalyzeFilter f, JLabel state) {
        panel.add(new JLabel(f.getDisplayName()));
        panel.add(new JLabel(f.getOutputChannel() + " " + f.getOperator()));
        JSpinner limit = new JSpinner(new SpinnerNumberModel(f.getDefaultValue(), null, null, 1.0));
        limit.setEnabled(f.isUserAdjustable());
        panel.add(limit);
        panel.add(state);
        return limit;
    }
}
