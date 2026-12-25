package com.rusefi.ui.widgets.tune.autotune;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The lambda delay table, on its own: how late the wideband sees a fuel change, which the VE learner needs to
 * pair each lambda reading with the rpm and load that made it. Three ways to set it:
 * <ul>
 *     <li><b>Presets</b>: typical engine and exhaust layouts, sized to this engine ({@link DelayModel.Preset});</li>
 *     <li><b>Calculator</b>: the same model from the user's answers about the engine, exhaust and wideband;</li>
 *     <li><b>Tuner</b>: measures it on the car with short mixture steps where the driver holds steady and fills
 *     the table once the tested points cover enough of it ({@link DelayTester}).</li>
 * </ul>
 * Presets and the calculator show a preview on the table (italic) until "Use this table". Double-click a cell
 * to set it by hand.
 */
public final class LambdaDelayWindow extends JDialog {
    /** What the window needs from the autotune page. */
    public interface Host {
        AutotuneSession session();

        AutotuneSettings settings();

        void applySettings(AutotuneSettings s);

        /** Puts the table in use for the learner. */
        void useDelayTable(double[][] deadTime, double lag, String source, boolean[][] measured);

        void resetDelayToFormula();

        double displacementLiters();

        int cylinders();

        /** Starts the delay tuner after the driver agreed to sudden mixture changes; false when it cannot start. */
        boolean startDelayTuner();

        void stopDelayTuner();

        boolean isDelayTunerRunning();

        /** Fills the table from the tuner's results now; false when there are none or the user cancels. */
        boolean fillDelayTableNow();

        void clearDelayResults();

        double delayCoverage();

        void log(String line);
    }

    private final Host host;
    private final JTabbedPane methods;
    private final VeGridView grid = new VeGridView();
    private final JLabel inUse = new JLabel();
    private final Timer refresh = new Timer(250, e -> refresh());
    private double[][] preview;
    private String previewSource;
    private double previewLag;
    private AutotuneSession shownSession;
    private String lastSource;

    // presets
    private final JList<DelayModel.Preset> presets = new JList<>(DelayModel.presets().toArray(new DelayModel.Preset[0]));
    private final JLabel presetText = new JLabel();
    private final JComboBox<DelayModel.Sensor> presetSensor = new JComboBox<>(DelayModel.Sensor.values());

    // calculator
    private final JSpinner displacement = spinner(2.0, 0.05, 20, 0.1);
    private final JSpinner cylinders = spinner(4, 1, 16, 1);
    private final JComboBox<DelayModel.Feed> feed = new JComboBox<>(DelayModel.Feed.values());
    private final JSpinner primaryLength = spinner(35, 0, 300, 1);
    private final JSpinner primaryDiameter = spinner(38, 15, 120, 1);
    private final JSpinner pipeLength = spinner(30, 0, 500, 1);
    private final JSpinner pipeDiameter = spinner(50, 15, 150, 1);
    private final JCheckBox turbo = new JCheckBox("Turbo before the sensor");
    private final JSpinner turbineVolume = spinner(0.5, 0, 5, 0.05);
    private final JComboBox<DelayModel.Sensor> sensor = new JComboBox<>(DelayModel.Sensor.values());
    private final JSpinner egtLight = spinner(400, 150, 900, 10);
    private final JSpinner egtFull = spinner(800, 300, 1100, 10);
    private boolean loadingCalculator;

    // tuner
    private final JToggleButton tunerToggle = new JToggleButton("Start delay tuner");
    private final JLabel tunerStatus = new JLabel();
    private final SettingsForm tunerForm = new SettingsForm();

    public LambdaDelayWindow(Window owner, Host host) {
        super(owner, "Lambda delay", ModalityType.MODELESS);
        this.host = host;
        setDefaultCloseOperation(HIDE_ON_CLOSE);

        methods = new JTabbedPane();
        methods.addTab("Presets", presetsTab());
        methods.addTab("Calculator", calculatorTab());
        methods.addTab("Tuner", tunerTab());
        methods.addChangeListener(e -> {
            if (methods.getSelectedIndex() == 1) {
                calculate();
            } else if (methods.getSelectedIndex() == 0) {
                showPreset();
            } else {
                clearPreview();
            }
        });
        methods.setPreferredSize(new Dimension(470, 560));

        grid.setShow(VeGridView.Show.DELAY);
        grid.setPreferredSize(new Dimension(620, 520));
        grid.setActions(new VeGridView.Actions() {
            @Override
            public void doubleClicked(int r, int c) {
                editCells(Collections.singletonList(new int[]{r, c}));
            }

            @Override
            public void popup(MouseEvent e, List<int[]> selection) {
                JPopupMenu m = new JPopupMenu();
                JMenuItem edit = new JMenuItem("Set dead time…");
                edit.addActionListener(a -> editCells(selection));
                m.add(edit);
                m.show(grid, e.getX(), e.getY());
            }

            @Override
            public void selectionChanged(List<int[]> selection) {
            }
        });

        inUse.setFont(inUse.getFont().deriveFont(Font.BOLD));
        JPanel top = new JPanel(new BorderLayout());
        top.setBorder(BorderFactory.createEmptyBorder(6, 8, 2, 8));
        top.add(inUse, BorderLayout.CENTER);

        JButton smooth = new JButton("Smooth");
        smooth.setToolTipText("Evens out the table in use; tested cells keep their results");
        smooth.addActionListener(e -> smooth());
        JButton formula = new JButton("Back to the generic formula");
        formula.addActionListener(e -> {
            host.resetDelayToFormula();
            clearPreview();
        });
        JButton close = new JButton("Close");
        close.addActionListener(e -> setVisible(false));
        JLabel hint = new JLabel("Double-click a cell to set it. Bold: tested on the car; italic: preview or filled.");
        hint.setForeground(AutotunePalette.muted());
        JPanel bottom = new JPanel(new BorderLayout());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 6, 4));
        buttons.add(smooth);
        buttons.add(formula);
        buttons.add(close);
        bottom.add(hint, BorderLayout.WEST);
        bottom.add(buttons, BorderLayout.EAST);
        bottom.setBorder(BorderFactory.createEmptyBorder(0, 8, 4, 4));

        JPanel table = new JPanel(new BorderLayout());
        table.setBorder(BorderFactory.createTitledBorder("Dead time (ms)"));
        table.add(grid);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, methods, table);
        split.setResizeWeight(0);
        JPanel content = new JPanel(new BorderLayout(4, 4));
        content.add(top, BorderLayout.NORTH);
        content.add(split, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        setContentPane(content);
        pack();
        setLocationRelativeTo(owner);
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentShown(java.awt.event.ComponentEvent e) {
                refresh.start();
                loadEngine();
                methods.setSelectedIndex(openingTab());
                refresh();
            }

            @Override
            public void componentHidden(java.awt.event.ComponentEvent e) {
                refresh.stop();
            }
        });
    }

    // ------------------------------------------------------------------ presets

    private JComponent presetsTab() {
        JPanel p = new JPanel(new BorderLayout(6, 6));
        p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JLabel intro = new JLabel(html("Pick the layout closest to yours. Pipe sizes follow this engine's displacement "
            + "and cylinder count; the table previews on the right."));
        p.add(intro, BorderLayout.NORTH);
        presets.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        presets.setSelectedIndex(0);
        presets.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                showPreset();
            }
        });
        JPanel centre = new JPanel(new BorderLayout(4, 6));
        centre.add(new JScrollPane(presets), BorderLayout.CENTER);
        JPanel details = new JPanel(new BorderLayout(4, 4));
        details.add(presetText, BorderLayout.NORTH);
        JPanel sensorRow = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
        sensorRow.add(new JLabel("Wideband:"));
        presetSensor.setSelectedItem(DelayModel.Sensor.CAN);
        presetSensor.addActionListener(e -> showPreset());
        sensorRow.add(presetSensor);
        details.add(sensorRow, BorderLayout.CENTER);
        centre.add(details, BorderLayout.SOUTH);
        p.add(centre, BorderLayout.CENTER);
        JButton use = new JButton("Use this table");
        use.addActionListener(e -> usePreview());
        JButton edit = new JButton("Adjust in the calculator");
        edit.addActionListener(e -> {
            loadCalculator(presetModel());
            ((JTabbedPane) SwingUtilities.getAncestorOfClass(JTabbedPane.class, p)).setSelectedIndex(1);
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        buttons.add(use);
        buttons.add(edit);
        p.add(buttons, BorderLayout.SOUTH);
        return p;
    }

    private DelayModel presetModel() {
        DelayModel.Preset preset = presets.getSelectedValue();
        if (preset == null) {
            preset = DelayModel.presets().get(0);
        }
        return preset.model(host.displacementLiters(), host.cylinders(), (DelayModel.Sensor) presetSensor.getSelectedItem());
    }

    private void showPreset() {
        DelayModel.Preset preset = presets.getSelectedValue();
        if (preset == null) {
            return;
        }
        DelayModel m = presetModel();
        presetText.setText(html("<b>" + preset.name + "</b><br>" + preset.description + "<br><br><i>"
            + m.describe() + "</i>" + rangeText(m)));
        setPreview(m, "Preset: " + preset.name);
    }

    // ------------------------------------------------------------------ calculator

    private JComponent calculatorTab() {
        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        int[] row = {0};
        heading(form, row, "Engine");
        field(form, row, "Displacement (L)", displacement, "Read from the tune when it has it");
        field(form, row, "Cylinders", cylinders, null);
        heading(form, row, "Exhaust up to the sensor");
        field(form, row, "Cylinders that reach the sensor", feed,
            "All for one sensor after a merge; one bank for a V engine with a sensor per bank; one for a sensor in a single head pipe");
        field(form, row, "Header pipe length (cm)", primaryLength, "Exhaust valve to where the pipes merge (or to the sensor, with one cylinder)");
        field(form, row, "Header pipe inner diameter (mm)", primaryDiameter, null);
        field(form, row, "Merge to sensor length (cm)", pipeLength, "Collector, turbine outlet or downpipe up to the sensor; 0 when the sensor is in the header pipe");
        field(form, row, "That pipe's inner diameter (mm)", pipeDiameter, null);
        GridBagConstraints c = constraints(0, row[0]++);
        c.gridwidth = 2;
        form.add(turbo, c);
        field(form, row, "Turbine housing volume (L)", turbineVolume, "About 0.25 L per litre of engine if unsure");
        heading(form, row, "Wideband and exhaust heat");
        field(form, row, "Wideband", sensor, "The controller's own processing and the link to the ECU add delay and smoothing");
        field(form, row, "Exhaust temperature, light load (°C)", egtLight, "Hotter gas is thinner and moves faster");
        field(form, row, "Exhaust temperature, full load (°C)", egtFull, null);
        c = constraints(0, row[0]++);
        c.weighty = 1;
        form.add(new JPanel(), c);

        sensor.setSelectedItem(DelayModel.Sensor.CAN);
        for (JComponent comp : new JComponent[]{displacement, cylinders, primaryLength, primaryDiameter, pipeLength,
            pipeDiameter, turbineVolume, egtLight, egtFull}) {
            ((JSpinner) comp).addChangeListener(e -> calculate());
        }
        feed.addActionListener(e -> calculate());
        sensor.addActionListener(e -> calculate());
        turbo.addActionListener(e -> {
            turbineVolume.setEnabled(turbo.isSelected());
            calculate();
        });
        turbineVolume.setEnabled(false);

        JPanel p = new JPanel(new BorderLayout(4, 4));
        p.add(new JScrollPane(form, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER));
        JButton use = new JButton("Use this table");
        use.addActionListener(e -> usePreview());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 4));
        buttons.add(use);
        p.add(buttons, BorderLayout.SOUTH);
        return p;
    }

    private DelayModel calculatorModel() {
        DelayModel m = new DelayModel();
        m.displacementLiters = number(displacement);
        m.cylinders = (int) Math.round(number(cylinders));
        m.feed = (DelayModel.Feed) feed.getSelectedItem();
        m.primaryLength = number(primaryLength) / 100;
        m.primaryDiameter = number(primaryDiameter);
        m.pipeLength = number(pipeLength) / 100;
        m.pipeDiameter = number(pipeDiameter);
        m.turbineVolume = turbo.isSelected() ? number(turbineVolume) : 0;
        m.sensor = (DelayModel.Sensor) sensor.getSelectedItem();
        m.egtLight = number(egtLight);
        m.egtFull = Math.max(m.egtLight, number(egtFull));
        return m;
    }

    private void loadCalculator(DelayModel m) {
        loadingCalculator = true;
        displacement.setValue(m.displacementLiters);
        cylinders.setValue((double) m.cylinders);
        feed.setSelectedItem(m.feed);
        primaryLength.setValue(Math.round(m.primaryLength * 100) * 1.0);
        primaryDiameter.setValue((double) Math.round(m.primaryDiameter));
        pipeLength.setValue(Math.round(m.pipeLength * 100) * 1.0);
        pipeDiameter.setValue((double) Math.round(m.pipeDiameter));
        turbo.setSelected(m.turbineVolume > 0);
        turbineVolume.setEnabled(m.turbineVolume > 0);
        turbineVolume.setValue(m.turbineVolume > 0 ? Math.round(m.turbineVolume * 20) / 20.0 : 0.5);
        sensor.setSelectedItem(m.sensor);
        egtLight.setValue(m.egtLight);
        egtFull.setValue(m.egtFull);
        loadingCalculator = false;
        calculate();
    }

    private void calculate() {
        if (loadingCalculator || !isVisible()) {
            return;
        }
        setPreview(calculatorModel(), "Calculator");
    }

    // ------------------------------------------------------------------ tuner

    private JComponent tunerTab() {
        JPanel p = new JPanel(new BorderLayout(6, 6));
        p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        JLabel intro = new JLabel(html("Measures the delay on the car. Each time you hold rpm and load steady for about "
            + "a second, the mixture is made richer for under a second and the wideband's answer is timed. The car can "
            + "bog or jump at each step, so only use it somewhere safe. The table fills itself once tested points, "
            + "their neighbours and the cells between them cover the set share of it. VE learning goes on between "
            + "steps when it is running."));
        intro.setAlignmentX(LEFT_ALIGNMENT);
        north.add(intro);
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 6));
        row.setAlignmentX(LEFT_ALIGNMENT);
        row.add(tunerToggle);
        JButton fill = new JButton("Fill now");
        fill.setToolTipText("Fills the table from the results so far, without waiting for the coverage");
        fill.addActionListener(e -> host.fillDelayTableNow());
        row.add(fill);
        JButton clear = new JButton("Clear results");
        clear.addActionListener(e -> host.clearDelayResults());
        row.add(clear);
        north.add(row);
        tunerStatus.setAlignmentX(LEFT_ALIGNMENT);
        north.add(tunerStatus);
        p.add(north, BorderLayout.NORTH);

        tunerToggle.addActionListener(e -> {
            if (tunerToggle.isSelected()) {
                if (!host.startDelayTuner()) {
                    tunerToggle.setSelected(false);
                }
            } else {
                host.stopDelayTuner();
            }
            refresh();
        });

        tunerForm.section("Steps")
            .check("Enrich steps", "stepEnrich", "+% VE on the 3×3 cells around the point for under a second")
            .number("Enrich step %", "stepEnrichPercent", 1, 20, 0.5, null)
            .check("Lean steps", "stepLean", "Only below the load limit and near target")
            .number("Lean step %", "stepLeanPercent", 1, 15, 0.5, null)
            .number("Lean steps below load", "stepLeanLoadMax", 0, 200, 1, null)
            .number("Lean steps within % of target", "stepLeanLambdaWindowPercent", 0, 30, 0.5, null)
            .check("Time fuel cut events (passive)", "stepFuelCut", "Changes nothing; times the ECU's own fuel cut");
        tunerForm.section("Testing and filling")
            .number("Steady before a step (s)", "delaySteadySeconds", 0.2, 5, 0.1, "Twice as long below 1500 rpm")
            .number("Tests per cell", "testsPerCell", 1, 10, 1, null)
            .number("Fill the table at coverage (%)", "delayFillCoveragePercent", 30, 100, 5,
                "Tested cells, their neighbours and the cells between them");
        tunerForm.section("Generic formula (used until a table is set)")
            .number("a (s)", "delayA", 0, 0.5, 0.001, "dead time = a + b / (rpm × load)")
            .number("b", "delayB", 0, 100000, 100, null)
            .number("Sensor lag (s)", "delayLag", 0, 1, 0.005, null);
        JPanel settings = new JPanel(new BorderLayout());
        settings.add(new JScrollPane(tunerForm, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER));
        JButton apply = new JButton("Apply settings");
        apply.addActionListener(e -> {
            AutotuneSettings s = host.settings().copy();
            tunerForm.write(s);
            host.applySettings(s);
        });
        JLabel noSpark = new JLabel("Spark cut steps are not offered: they leave unburned fuel in the exhaust.");
        noSpark.setForeground(AutotunePalette.muted());
        JPanel south = new JPanel(new BorderLayout());
        south.add(noSpark, BorderLayout.CENTER);
        south.add(apply, BorderLayout.EAST);
        settings.add(south, BorderLayout.SOUTH);
        p.add(settings, BorderLayout.CENTER);
        return p;
    }

    // ------------------------------------------------------------------ table

    private void setPreview(DelayModel m, String source) {
        AutotuneSession s = host.session();
        if (s == null) {
            return;
        }
        preview = m.table(s.learner().rpmAxis, s.learner().loadAxis);
        previewSource = source;
        previewLag = m.lag();
        grid.setDelayPreview(preview, null);
    }

    private void clearPreview() {
        preview = null;
        previewSource = null;
        grid.setDelayPreview(null, null);
    }

    private void usePreview() {
        if (preview == null) {
            JOptionPane.showMessageDialog(this, "Open a VE table on the autotune page first.");
            return;
        }
        host.useDelayTable(preview, previewLag, previewSource, null);
        host.log(String.format(Locale.ROOT, "Lambda delay: using %s (lag %.0f ms)", previewSource, previewLag * 1000));
        clearPreview();
        refresh();
    }

    private void editCells(List<int[]> cells) {
        AutotuneSession s = host.session();
        if (s == null || cells.isEmpty()) {
            return;
        }
        VeLearner l = s.learner();
        double[][] table = preview != null ? preview : currentTable(s);
        int[] first = cells.get(0);
        String text = JOptionPane.showInputDialog(this, "Dead time (ms)",
            String.format(Locale.ROOT, "%.0f", table[first[0]][first[1]] * 1000));
        if (text == null) {
            return;
        }
        double v;
        try {
            v = Double.parseDouble(text.trim().replace(',', '.')) / 1000;
        } catch (NumberFormatException e) {
            return;
        }
        if (!(v > 0)) {
            return;
        }
        for (int[] rc : cells) {
            table[rc[0]][rc[1]] = v;
        }
        if (preview != null) {
            grid.setDelayPreview(preview, null);
            return;
        }
        String source = s.delay().source();
        host.useDelayTable(table, s.delay().lag(), source.endsWith("(edited)") ? source : source + " (edited)", null);
        host.log(String.format(Locale.ROOT, "Lambda delay: set %d cells to %.0f ms (%.0f rpm / %.0f)", cells.size(), v * 1000,
            l.rpmAxis[first[1]], l.loadAxis[first[0]]));
    }

    /** The table in use, or the formula's values on the grid. */
    private static double[][] currentTable(AutotuneSession s) {
        VeLearner l = s.learner();
        double[][] t = new double[l.rows][l.cols];
        for (int r = 0; r < l.rows; r++) {
            for (int c = 0; c < l.cols; c++) {
                t[r][c] = s.delay().deadTime(l.rpmAxis[c], l.loadAxis[r]);
            }
        }
        return t;
    }

    private void smooth() {
        AutotuneSession s = host.session();
        if (s == null) {
            return;
        }
        double[][] src = currentTable(s);
        double[][] out = Grids.copy(src);
        DelayTester tester = s.delayTester();
        for (int r = 0; r < src.length; r++) {
            for (int c = 0; c < src[0].length; c++) {
                if (tester != null && !tester.results(r, c).isEmpty()) {
                    continue;
                }
                double sum = 0;
                int n = 0;
                for (int dr = -1; dr <= 1; dr++) {
                    for (int dc = -1; dc <= 1; dc++) {
                        int rr = r + dr, cc = c + dc;
                        if (rr >= 0 && cc >= 0 && rr < src.length && cc < src[0].length) {
                            sum += src[rr][cc];
                            n++;
                        }
                    }
                }
                out[r][c] = 0.5 * src[r][c] + 0.5 * sum / n;
            }
        }
        String source = s.delay().source();
        host.useDelayTable(out, s.delay().lag(), source.endsWith("(smoothed)") ? source : source + " (smoothed)", null);
        host.log("Lambda delay: smoothed the table");
        refresh();
    }

    /** The tuner while it runs or has results, the calculator when its table is in use, else the presets. */
    private int openingTab() {
        AutotuneSession s = host.session();
        if (s == null) {
            return 0;
        }
        if (host.isDelayTunerRunning() || (s.delayTester() != null && s.delayTester().measuredCount() > 0)) {
            return 2;
        }
        return s.delay().source().startsWith("Calculator") ? 1 : 0;
    }

    /** Engine size from the tune into the calculator, the first time a session is shown. */
    private void loadEngine() {
        AutotuneSession s = host.session();
        if (s != null && s != shownSession) {
            shownSession = s;
            grid.setSession(s, null);
            grid.setShow(VeGridView.Show.DELAY);
            DelayModel m = presetModel();
            loadCalculator(m);
            tunerForm.read(host.settings());
            showPreset();
        }
    }

    void refresh() {
        AutotuneSession s = host.session();
        if (s != shownSession) {
            loadEngine();
        }
        if (s == null) {
            inUse.setText("Open a VE table on the autotune page to set its lambda delay");
            tunerStatus.setText("");
            return;
        }
        String source = s.delay().source();
        if (lastSource != null && !source.equals(lastSource) && preview != null && !source.equals(previewSource)) {
            // the table in use changed (the tuner filled it): show it, not an older preview
            clearPreview();
        }
        lastSource = source;
        inUse.setText(String.format(Locale.ROOT, "In use: %s · lag %.0f ms%s", s.delay().source(), s.delay().lag() * 1000,
            preview != null ? " · showing a preview: " + previewSource : ""));
        boolean running = host.isDelayTunerRunning();
        if (tunerToggle.isSelected() != running) {
            tunerToggle.setSelected(running);
        }
        tunerToggle.setText(running ? "Stop delay tuner" : "Start delay tuner");
        DelayTester t = s.delayTester();
        tunerStatus.setText(t == null ? "" : html(String.format(Locale.ROOT,
            "<b>%s</b><br>%d results, %d rejected · tested points cover %.0f %% of the table (fills at %.0f %%)",
            running ? t.status() : "Stopped", t.measuredCount(), t.rejectedCount(), host.delayCoverage() * 100,
            host.settings().delayFillCoveragePercent)));
        if (preview == null) {
            // the table in use, with the cells tested on the car in bold
            grid.setDelayPreview(null, t == null || t.measuredCount() == 0 ? null : tested(t, s.learner()));
        }
        grid.repaint();
    }

    private static boolean[][] tested(DelayTester t, VeLearner l) {
        boolean[][] out = new boolean[l.rows][l.cols];
        for (int r = 0; r < l.rows; r++) {
            for (int c = 0; c < l.cols; c++) {
                out[r][c] = !t.results(r, c).isEmpty();
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ helpers

    private static String rangeText(DelayModel m) {
        return String.format(Locale.ROOT, "<br>About %.0f ms at idle (800 rpm, 30 kPa), %.0f ms at 3000 rpm / 100 kPa, lag %.0f ms",
            m.deadTime(800, 30) * 1000, m.deadTime(3000, 100) * 1000, m.lag() * 1000);
    }

    private static String html(String text) {
        return "<html><div style='width:420px'>" + text + "</div></html>";
    }

    private static JSpinner spinner(double value, double min, double max, double step) {
        JSpinner s = new JSpinner(new SpinnerNumberModel(value, min, max, step));
        ((JSpinner.DefaultEditor) s.getEditor()).getTextField().setColumns(6);
        return s;
    }

    private static double number(JSpinner s) {
        return ((Number) s.getValue()).doubleValue();
    }

    private static GridBagConstraints constraints(int x, int y) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = x;
        c.gridy = y;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(2, 4, 2, 4);
        return c;
    }

    private static void heading(JPanel form, int[] row, String text) {
        JLabel l = new JLabel(text);
        l.setFont(l.getFont().deriveFont(Font.BOLD));
        GridBagConstraints c = constraints(0, row[0]++);
        c.gridwidth = 2;
        c.insets = new Insets(10, 4, 2, 4);
        form.add(l, c);
    }

    private static void field(JPanel form, int[] row, String label, JComponent editor, String help) {
        form.add(new JLabel(label), constraints(0, row[0]));
        form.add(editor, constraints(1, row[0]++));
        if (help != null) {
            JLabel h = new JLabel("<html><div style='width:380px'>" + help + "</div></html>");
            h.setForeground(AutotunePalette.muted());
            h.setFont(h.getFont().deriveFont(h.getFont().getSize2D() - 1f));
            GridBagConstraints c = constraints(0, row[0]++);
            c.gridwidth = 2;
            c.insets = new Insets(0, 4, 4, 4);
            form.add(h, c);
        }
    }
}
