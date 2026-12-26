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

    /** Conditions with hold-offs, rate thresholds, and the filter list with a hold time per row. */
    static final class FiltersTab extends JPanel {
        static final double STOICH = 14.7;
        private final SettingsForm form = new SettingsForm();
        private final Map<ExclusionFilter.Reason, JSpinner> hold = new java.util.EnumMap<>(ExclusionFilter.Reason.class);
        private final Map<ExclusionFilter.Reason, JCheckBox> enabled = new java.util.EnumMap<>(ExclusionFilter.Reason.class);
        private final List<Row> rows = new ArrayList<>();
        private final FilterModel model = new FilterModel();
        private final JTable table = new JTable(model);
        private final JLabel status = new JLabel(" ");
        private AutotuneSettings working = new AutotuneSettings();
        private Roles roles = new Roles();
        private Set<String> channels = java.util.Collections.emptySet();
        private Map<String, Double> live = java.util.Collections.emptyMap();
        private boolean afr;

        /** Conditions in groups, shown in two columns: engine on the left, the rest on the right. */
        private static final Object[][] GROUPS = {
            {"Engine", ExclusionFilter.Reason.CRANKING, ExclusionFilter.Reason.TRIGGER_ERROR,
                ExclusionFilter.Reason.FUEL_CUT, ExclusionFilter.Reason.OVERRUN},
            {"Fuelling", ExclusionFilter.Reason.ACCEL_ENRICH, ExclusionFilter.Reason.WALL_WETTING, ExclusionFilter.Reason.TRANSIENT},
            {"Sensors", ExclusionFilter.Reason.WIDEBAND},
        };

        /** One row of the filter list: the RPM or mixture range, or a filter (INI or the user's). */
        static final class Row {
            enum Kind {RPM, MIXTURE, FILTER}

            final Kind kind;
            boolean on = true;
            double lo, hi, holdSeconds;
            CustomFilter filter;
            String merged;

            Row(Kind kind) {
                this.kind = kind;
            }

            String name() {
                return kind == Kind.RPM ? "RPM" : kind == Kind.MIXTURE ? "Mixture" : filter.name;
            }

            String source() {
                return kind != Kind.FILTER ? "Built-in" : filter.source == CustomFilter.Source.INI ? "INI" : "Yours";
            }
        }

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
                    on.setToolTipText("Unticked: " + r.label.toLowerCase(Locale.ROOT) + " never stops learning");
                    JSpinner sp = new JSpinner(new SpinnerNumberModel(0.0, 0.0, 30.0, 0.1));
                    ((JSpinner.DefaultEditor) sp.getEditor()).getTextField().setColumns(3);
                    sp.setToolTipText("Hold-off after " + r.label.toLowerCase(Locale.ROOT) + " clears");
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
                .number("TPS change max %/s", "tpsRateMax", 1, 1000, 1, "Faster: transient")
                .number("MAP change max kPa/s", "mapRateMax", 1, 2000, 1, "Faster: transient")
                .number("RPM change max rpm/s", "rpmRateMax", 10, 20000, 10, "Faster: transient")
                .number("Overrun: TPS at most %", "overrunTpsMax", 0, 20, 0.5, null)
                .number("Overrun: RPM from", "overrunRpmMin", 0, 8000, 50, null);

            table.setFillsViewportHeight(true);
            table.setRowHeight(22);
            table.getColumnModel().getColumn(COL_MODE).setCellEditor(
                new DefaultCellEditor(new JComboBox<>(CustomFilter.Mode.values())));
            int[] widths = {34, 130, 200, 70, 60, 110, 140};
            for (int i = 0; i < widths.length; i++) {
                table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
            }
            table.setPreferredScrollableViewportSize(new Dimension(760, table.getRowHeight() * 8));
            JPanel list = new JPanel(new BorderLayout(4, 4));
            list.setBorder(BorderFactory.createTitledBorder(
                "Filter list · ticked rows stop learning while their condition holds, plus their hold time"));
            list.add(new JScrollPane(table));
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEADING));
            JButton add = new JButton("Add…");
            JButton remove = new JButton("Remove");
            buttons.add(add);
            buttons.add(remove);
            buttons.add(status);
            list.add(buttons, BorderLayout.SOUTH);
            add.setToolTipText("Add your own filter, e.g. clt > 60 or rpm > 1500 && tps < 80");
            remove.setToolTipText("Remove one of your own filters; built-in and INI rows can only be switched off");
            add.addActionListener(e -> {
                String expr = JOptionPane.showInputDialog(this,
                    "Expression (names: role aliases like clt, rpm, tps, map, iat, vss, gear, or channel names)", "clt > 60");
                if (expr == null) {
                    return;
                }
                try {
                    Row r = new Row(Row.Kind.FILTER);
                    r.filter = CustomFilter.parse(expr, CustomFilter.Mode.REQUIRE, 0);
                    rows.add(r);
                    model.fireTableDataChanged();
                    validateRows();
                } catch (IllegalArgumentException ex) {
                    JOptionPane.showMessageDialog(this, ex.getMessage());
                }
            });
            remove.addActionListener(e -> {
                int row = table.getSelectedRow();
                if (row >= 0 && rows.get(row).kind == Row.Kind.FILTER && rows.get(row).filter.source == CustomFilter.Source.USER) {
                    rows.remove(row);
                    model.fireTableDataChanged();
                    validateRows();
                }
            });

            JPanel column = new JPanel();
            column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
            for (JComponent c : new JComponent[]{conditions, form, list}) {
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

        /** The form, the condition switches and the filter list into s. */
        void write(AutotuneSettings s) {
            if (table.isEditing()) {
                table.getCellEditor().stopCellEditing();
            }
            form.write(s);
            for (Map.Entry<ExclusionFilter.Reason, JSpinner> en : hold.entrySet()) {
                s.holdOffSeconds.put(en.getKey(), ((Number) en.getValue().getValue()).doubleValue());
            }
            s.disabledConditions.clear();
            for (Map.Entry<ExclusionFilter.Reason, JCheckBox> en : enabled.entrySet()) {
                if (!en.getValue().isSelected()) {
                    s.disabledConditions.add(en.getKey());
                }
            }
            s.customFilters.clear();
            for (Row r : rows) {
                switch (r.kind) {
                    case RPM:
                        s.rpmFilterEnabled = r.on;
                        s.crankingRpm = r.lo;
                        s.rpmMax = r.hi;
                        s.rpmFilterHold = r.holdSeconds;
                        break;
                    case MIXTURE:
                        s.mixtureFilterEnabled = r.on;
                        s.lambdaMin = r.lo;
                        s.lambdaMax = r.hi;
                        s.mixtureFilterHold = r.holdSeconds;
                        break;
                    default:
                        s.customFilters.add(r.filter.copy());
                }
            }
            s.syncIniOverrides();
        }

        void setAfrDisplay(boolean afr) {
            if (this.afr != afr) {
                this.afr = afr;
                model.fireTableDataChanged();
            }
        }

        void writeForTests(AutotuneSettings s) {
            write(s);
        }

        JTable tableForTests() {
            return table;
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
            form.read(working);
            for (Map.Entry<ExclusionFilter.Reason, JSpinner> en : hold.entrySet()) {
                en.getValue().setValue(working.holdOff(en.getKey()));
                boolean on = working.isConditionEnabled(en.getKey());
                enabled.get(en.getKey()).setSelected(on);
                en.getValue().setEnabled(on);
            }
            rows.clear();
            Row rpm = new Row(Row.Kind.RPM);
            rpm.on = working.rpmFilterEnabled;
            rpm.lo = working.crankingRpm;
            rpm.hi = working.rpmMax;
            rpm.holdSeconds = working.rpmFilterHold;
            rows.add(rpm);
            Row mix = new Row(Row.Kind.MIXTURE);
            mix.on = working.mixtureFilterEnabled;
            mix.lo = working.lambdaMin;
            mix.hi = working.lambdaMax;
            mix.holdSeconds = working.mixtureFilterHold;
            rows.add(mix);
            // INI filters on the RPM or lambda channel are part of these rows
            rpm.merged = working.mergedIniFilters.get("RPM");
            mix.merged = working.mergedIniFilters.get("Mixture");
            // the INI's rows first, then the user's
            for (CustomFilter f : working.customFilters) {
                if (f.source == CustomFilter.Source.INI) {
                    Row r = new Row(Row.Kind.FILTER);
                    r.filter = f.copy();
                    rows.add(r);
                }
            }
            for (CustomFilter f : working.customFilters) {
                if (f.source == CustomFilter.Source.USER) {
                    Row r = new Row(Row.Kind.FILTER);
                    r.filter = f.copy();
                    rows.add(r);
                }
            }
            model.fireTableDataChanged();
            validateRows();
        }

        private void validateRows() {
            StringBuilder sb = new StringBuilder();
            for (Row r : rows) {
                if (r.kind != Row.Kind.FILTER || r.filter.source != CustomFilter.Source.USER) {
                    continue;
                }
                List<String> unknown = r.filter.unknownNames(roles, channels);
                if (!unknown.isEmpty()) {
                    sb.append(r.filter.expression).append(": unknown ").append(String.join(", ", unknown)).append("  ");
                }
            }
            status.setText(sb.length() == 0 ? "All names found in the INI" : sb.toString());
            status.setForeground(sb.length() == 0 ? new Color(0x2e7d32) : new Color(0xc62828)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        }

        private void error(String text) {
            status.setText(text);
            status.setForeground(new Color(0xc62828)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        }

        static final int COL_ON = 0, COL_NAME = 1, COL_CONDITION = 2, COL_MODE = 3, COL_HOLD = 4, COL_SOURCE = 5, COL_LIVE = 6;

        private String rangeText(Row r) {
            if (r.kind == Row.Kind.RPM) {
                return String.format(Locale.ROOT, "outside %.0f to %.0f rpm", r.lo, r.hi);
            }
            double k = afr ? STOICH : 1;
            return String.format(Locale.ROOT, afr ? "outside %.1f to %.1f AFR" : "outside %.2f to %.2f λ", r.lo * k, r.hi * k);
        }

        private String liveText(Row r) {
            if (live.isEmpty()) {
                return "";
            }
            Sample s = new Sample(0, live, roles);
            if (r.kind == Row.Kind.RPM || r.kind == Row.Kind.MIXTURE) {
                double v = r.kind == Row.Kind.RPM ? s.rpm() : s.lambda();
                if (!Double.isFinite(v)) {
                    return "No data";
                }
                boolean in = v >= r.lo && v <= r.hi;
                String shown = r.kind == Row.Kind.RPM ? String.format(Locale.ROOT, "%.0f", v)
                    : String.format(Locale.ROOT, afr ? "%.1f" : "%.3f", v * (afr ? STOICH : 1));
                return shown + "  " + (in ? "Pass" : "Blocked");
            }
            return r.filter.allows(s) ? "Pass" : "Blocked";
        }

        private final class FilterModel extends AbstractTableModel {
            final String[] cols = {"On", "Filter", "Stops learning when", "Mode", "Hold (s)", "Source", "Live"};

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
                Row row = rows.get(r);
                switch (c) {
                    case COL_ON:
                    case COL_HOLD:
                        return true;
                    case COL_CONDITION:
                        return row.kind != Row.Kind.FILTER || row.filter.source == CustomFilter.Source.USER || row.filter.valueEditable;
                    case COL_MODE:
                        return row.kind == Row.Kind.FILTER && row.filter.source == CustomFilter.Source.USER;
                    default:
                        return false;
                }
            }

            public Object getValueAt(int r, int c) {
                Row row = rows.get(r);
                switch (c) {
                    case COL_ON: return row.kind == Row.Kind.FILTER ? row.filter.enabled : row.on;
                    case COL_NAME: return row.kind == Row.Kind.MIXTURE ? (afr ? "Mixture (AFR)" : "Mixture (λ)") : row.name();
                    case COL_CONDITION:
                        if (row.kind != Row.Kind.FILTER) {
                            return rangeText(row);
                        }
                        return row.filter.mode == CustomFilter.Mode.REQUIRE ? "not " + row.filter.expression : row.filter.expression;
                    case COL_MODE:
                        return row.kind == Row.Kind.FILTER ? row.filter.mode : "Range";
                    case COL_HOLD: return row.kind == Row.Kind.FILTER ? row.filter.holdSeconds : row.holdSeconds;
                    case COL_SOURCE: return row.source() + (row.merged == null ? "" : " + INI");
                    default: return liveText(row);
                }
            }

            public void setValueAt(Object v, int r, int c) {
                Row row = rows.get(r);
                try {
                    switch (c) {
                        case COL_ON:
                            if (row.kind == Row.Kind.FILTER) {
                                row.filter.enabled = (Boolean) v;
                            } else {
                                row.on = (Boolean) v;
                            }
                            break;
                        case COL_HOLD:
                            double h = Math.max(0, Math.min(30, ((Number) v).doubleValue()));
                            if (row.kind == Row.Kind.FILTER) {
                                row.filter = row.filter.withHold(h);
                            } else {
                                row.holdSeconds = h;
                            }
                            break;
                        case COL_MODE:
                            row.filter = keep(row.filter, CustomFilter.parse(row.filter.expression, (CustomFilter.Mode) v, row.filter.holdSeconds));
                            break;
                        case COL_CONDITION:
                            setCondition(row, String.valueOf(v));
                            break;
                        default:
                    }
                    validateRows();
                } catch (IllegalArgumentException ex) {
                    error(ex.getMessage());
                }
            }
        }

        private static CustomFilter keep(CustomFilter old, CustomFilter n) {
            n.enabled = old.enabled;
            return n;
        }

        private static final java.util.regex.Pattern NUMBER = java.util.regex.Pattern.compile("-?[0-9]+(?:\\.[0-9]+)?");

        /** Ranges take two numbers ("400 to 9000"), INI rows a new value, user rows a whole expression. */
        private void setCondition(Row row, String text) {
            if (row.kind == Row.Kind.FILTER && row.filter.source == CustomFilter.Source.USER) {
                String expr = text.trim().startsWith("not ") ? text.trim().substring(4) : text;
                row.filter = keep(row.filter, CustomFilter.parse(expr, row.filter.mode, row.filter.holdSeconds));
                return;
            }
            List<Double> numbers = new ArrayList<>();
            java.util.regex.Matcher m = NUMBER.matcher(text);
            while (m.find()) {
                numbers.add(Double.parseDouble(m.group()));
            }
            if (row.kind == Row.Kind.FILTER) {
                if (numbers.isEmpty()) {
                    throw new IllegalArgumentException("Type the new value, e.g. 70");
                }
                row.filter = row.filter.withValue(numbers.get(numbers.size() - 1));
                return;
            }
            if (numbers.size() < 2) {
                throw new IllegalArgumentException("Type two numbers, e.g. 400 to 9000");
            }
            double lo = Math.min(numbers.get(0), numbers.get(1)), hi = Math.max(numbers.get(0), numbers.get(1));
            if (row.kind == Row.Kind.MIXTURE) {
                double k = afr ? STOICH : 1;
                lo = Math.max(0.3, lo / k);
                hi = Math.min(3.0, hi / k);
            }
            row.lo = lo;
            row.hi = hi;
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
