package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.opensr5.ini.VeAnalyzeMap;
import com.opensr5.ini.field.ArrayIniField;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.Field;
import com.rusefi.config.FieldType;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.SensorSubscription;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.widgets.tune.autotune.*;

import javax.swing.*;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseEvent;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * VE autotuner: corrects the VE table from the wideband and the target lambda table while you drive.
 * <p>
 * [tag:ve_autotune_page] A page of the Tuning tab: {@link CalibrationDialogWidget} shows it in the plot area
 * and hands it Tuning's own table editors for the VE and target tables, so cells are selected, adjusted and
 * undone like on any table page; this pane adds its marks ({@link VeAutotuneCellMarks}) and a right-click
 * menu (lock, authority, smoothing, revert). The pane outlives the page: the session pauses
 * while another page or tab shows and continues when the page comes back.
 * <p>
 * Tabs: Live &amp; Autotune, Mapping, Filters, Tuning settings, Log. Learned values are written to ECU RAM
 * through Tuning's working tune (so Tuning's write mode, undo and autosave apply); burning to flash is
 * always an explicit action. Without an ECU, the built-in simulator can drive a demo session.
 */
public final class VeAutotunePane extends JPanel {
    static final int TICK_MS = 50;
    static final int WRITE_MS = 500;
    static final int SAVE_MS = 30_000;

    private final UIContext context;
    private final SessionStore store = SessionStore.defaultStore();

    // top bar
    final JToggleButton start = new JToggleButton("Start tuning");
    final JLabel status = new JLabel("Waiting for a tune");
    /** Show the tune-count pie and the change bar in the VE cells. */
    private final JToggleButton pieBox = new JToggleButton("Progress", VeAutotuneCellMarks.legendIcon(VeLearner.Status.LEARNING), true);
    private final JToggleButton barBox = new JToggleButton("Change", VeAutotuneCellMarks.changeIcon(), true);
    /** One width for the status frame and the right-hand column under it, so their edges line up. */
    private static final int SIDE_WIDTH = 290;
    private final JComboBox<String> tableBox = new JComboBox<>();
    private final JButton tableMenu = new JButton("Table ▾");
    private final JButton revert = new JButton("Revert VE");
    private final JButton burn = new JButton("Burn to flash");
    /** The simulated engine: no longer on the page, kept for the tests and screenshots */
    private final JToggleButton demo = new JToggleButton("Simulator");
    private final JButton resetProgress = new JButton("Reset progress");
    // mode bar
    private final JComboBox<AutotuneSettings.Preset> presetBox = new JComboBox<>(AutotuneSettings.Preset.values());
    // windows
    private final JButton autofillButton = new JButton("Autofill");
    private JTabbedPane settingsWindowTabs;
    private final JButton filtersButton = new JButton("Filters");
    private final JButton settingsButton = new JButton("Tuning settings");
    private final JButton delayButton = new JButton("Lambda delay");
    private final JButton logButton = new JButton("Log");
    private final Map<String, JDialog> windows = new HashMap<>();
    private LambdaDelayWindow delayWindow;
    private int unreadWarnings;
    /** The simulator's VE table in Tuning's editor, while the simulator runs. */
    private SimulatorVeTable simTable;
    private TuningTableView simView;
    private long lastSimWriteMs;

    /** The simulator's table and the lambda delay table, which Tuning has no editor for. */
    final VeGridView grid = new VeGridView();
    /** Tuning's editors for the VE and target tables, or the grid above: one card shows. */
    private final CardLayout tableCards = new CardLayout();
    private final JPanel tableSlot = new JPanel(tableCards);
    private final VeAutotuneCellMarks marks = new VeAutotuneCellMarks();
    private TuningTableView veView;
    private boolean hasVeCard;
    private String[] shownIds;
    private Runnable rebuildPage;
    private double[][] targetValues;
    private long lastTargetCheckMs;
    private final LambdaChart chart = new LambdaChart();
    private final LambdaChart.Lights lights = new LambdaChart.Lights();
    /** The tune shows mixture as AFR (its useLambdaOnInterface is off) rather than lambda. */
    private boolean tuneShowsAfr;
    private long lastUnitCheckMs;
    private boolean unitShown;
    private final SidePanel side = new SidePanel();
    private final JTextArea log = new JTextArea();
    private final SettingsTabsAccess settingsTabs;

    private final javax.swing.Timer timer = new javax.swing.Timer(TICK_MS, e -> tick());

    // connection and tune
    private BinaryProtocol protocol;
    private IniFileModel ini;
    private List<VeAnalyzeMap> maps = new ArrayList<>();
    /**
     * [tag:front_rear_cylinders] Front / rear mode: one VE table per cylinder, each learned from its own wideband
     * and closed-loop correction at the same time. Empty in the usual one-table mode. The cylinder on screen lives
     * in the page's fields; the others learn and write in the background.
     */
    private final List<Cylinder> cylinders = new ArrayList<>();
    private Cylinder shownCylinder;
    private double[][] targetShownCurrent;

    /** One cylinder's VE table with everything learning and writing it needs. */
    static final class Cylinder {
        final String name;
        final int number;
        final int bank;
        VeAnalyzeMap map;
        VeAutotune.Grid veGrid;
        VeAutotune.Grid targetGrid;
        double[][] written;
        double[][] targetValues;
        double[][] targetShown;
        double quantum;
        boolean floatTable;
        Roles roles;
        AutotuneSession session;
        long writtenVersion;

        Cylinder(String name, int number, int bank) {
            this.name = name;
            this.number = number;
            this.bank = bank;
        }

        double tolerance() {
            return floatTable ? 1e-4 : quantum / 2 + 1e-9;
        }

        @Override
        public String toString() {
            return name + " · cylinder " + number + " · wideband " + bank;
        }
    }
    private VeAnalyzeMap map;
    private VeAutotune.Grid veGrid;
    private VeAutotune.Grid targetGrid;
    private double[][] written;
    private double quantum;
    private boolean floatTable;
    private boolean configuring;
    private boolean online;

    // session
    private AutotuneSettings settings = AutotuneSettings.of(AutotuneSettings.Preset.SAFE_FIRST_DRIVE);
    private Roles roles;
    AutotuneSession session;
    private final Set<String> subscribed = new LinkedHashSet<>();
    private SensorCentral.ResponseListenerToken listener;
    private AtomicReference<Map<String, Double>> pending;
    private long lastFrameMs;
    private long lastWriteMs;
    private long lastSaveMs;
    private long lastPaintMs;
    private long writtenVersion = -1;
    private int unburnedChanges;
    private int warningsShown;
    private Map<String, Double> lastFrame = Collections.emptyMap();
    private EngineSimulator simulator;
    private Autofill.Options autoUpdateOptions;
    private long lastAutoUpdateMs;
    /** The driver agreed to sudden mixture changes for delay testing; asked once per console session. */
    private boolean delayTestingAgreed;
    /** The delay tuner runs: its steps go on whether VE learning runs or not. */
    private boolean delayTuning;
    private int delayResultsSeen;
    private double delayCoverage;
    private final long startNanos = System.nanoTime();

    public VeAutotunePane(UIContext context) {
        super(new BorderLayout());
        this.context = context;
        settingsTabs = new SettingsTabsAccess(this::applySettings, this::applyRoles);

        add(buildLiveTab());
        log.setEditable(false);
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        autofillButton.addActionListener(e -> openAutofill());
        refreshAutofillButton();
        filtersButton.addActionListener(e -> openWindow("Filters", settingsTabs.filters(), new Dimension(940, 780)));
        settingsButton.addActionListener(e -> openWindow("Tuning settings", settingsWindowTabs(), new Dimension(720, 760)));
        logButton.addActionListener(e -> {
            unreadWarnings = 0;
            refreshLogButton();
            openWindow("Log", new JScrollPane(log), new Dimension(820, 480));
        });
        delayButton.setToolTipText("Presets, a calculator and an on-car tuner for the lambda delay table");
        delayButton.addActionListener(e -> openDelayWindow());
        settingsTabs.load(settings, new Roles(), Collections.emptySet());

        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
                if (isShowing()) {
                    if (!timer.isRunning()) {
                        tick();
                        timer.start();
                    }
                } else {
                    // the page is rebuilt by taking the pane out and putting it back in one event:
                    // only pause when it is still hidden afterwards
                    SwingUtilities.invokeLater(() -> {
                        if (!isShowing() && timer.isRunning()) {
                            timer.stop();
                            pause();
                            unsubscribe();
                            saveSession();
                        }
                    });
                }
            }
        });
    }

    // ------------------------------------------------------------------ layout

    /**
     * Reset progress: after a yes, every cell's samples, weighted hits, confidence, status and auto-lock start again,
     * and so do the driving-time counts; the VE values, manual locks and the delay table stay.
     */
    void resetProgress(boolean ask) {
        if (session == null) {
            return;
        }
        if (ask && JOptionPane.showConfirmDialog(this,
            "Reset the tune progress?\nEvery cell's hits, confidence and status start again (auto-locks too).\n"
                + "The VE values, your locks and the lambda delay table stay.",
            "Reset progress", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        session.resetProgress();
        for (Cylinder c : hiddenCylinders()) {
            c.session.resetProgress();
        }
        logLine("Progress reset: every cell starts collecting hits again");
        saveSession();
        repaintTables();
        side.refresh();
    }

    void toggleSimulatorForTests() {
        demo.doClick();
    }

    private JToggleButton chartToggle, coverageToggle;
    /** Static: the side panel, built in a field initialiser, needs it before the instance fields below */
    private static final java.util.prefs.Preferences viewPrefs =
        java.util.prefs.Preferences.userNodeForPackage(VeAutotunePane.class).node("veAutotune");

    /**
     * A flat "▾ title" button that shows or hides content; its state is kept in the page's preferences.
     */
    private JToggleButton collapser(String title, JComponent content, String prefKey) {
        JToggleButton b = new JToggleButton();
        b.setBorderPainted(false);
        b.setContentAreaFilled(false);
        b.setFocusPainted(false);
        b.setHorizontalAlignment(SwingConstants.LEADING);
        b.setMargin(new Insets(0, 2, 0, 2));
        b.setFont(b.getFont().deriveFont(Font.BOLD));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setAlignmentX(LEFT_ALIGNMENT);
        Runnable apply = () -> {
            b.setText((b.isSelected() ? "▾ " : "▸ ") + title);
            b.setToolTipText((b.isSelected() ? "Hide the " : "Show the ") + title.toLowerCase(Locale.ROOT));
            content.setVisible(b.isSelected());
            revalidate();
            repaint();
        };
        b.setSelected(viewPrefs.getBoolean(prefKey, true));
        b.addActionListener(e -> {
            viewPrefs.putBoolean(prefKey, b.isSelected());
            apply.run();
        });
        apply.run();
        return b;
    }

    JToggleButton chartToggleForTests() {
        return chartToggle;
    }

    JToggleButton coverageToggleForTests() {
        return coverageToggle;
    }

    boolean chartShownForTests() {
        return chart.isVisible();
    }

    boolean coverageShownForTests() {
        return coverageContent.isVisible();
    }

    /** The risk lines under coverage, and the "+N more" / "Show less" button last when there is one. */
    java.util.List<Component> riskItemsForTests() {
        side.refresh();
        return Arrays.asList(side.risks.getComponents());
    }

    private JPanel buildLiveTab() {
        // two rows of equal cells: every button and box the same size, the same gaps
        JPanel bars = new JPanel(new GridLayout(2, 6, 6, 6));
        bars.add(start);
        // the two view toggles share one cell evenly, like the buttons around them
        JPanel views = new JPanel(new GridLayout(1, 2, 4, 0));
        views.add(pieBox);
        views.add(barBox);
        bars.add(views);
        bars.add(tableMenu);
        bars.add(revert);
        bars.add(burn);
        bars.add(resetProgress);
        bars.add(presetBox);
        bars.add(autofillButton);
        bars.add(filtersButton);
        bars.add(settingsButton);
        bars.add(delayButton);
        bars.add(logButton);
        resetProgress.setToolTipText("Start the tune progress again: every cell's hits, confidence and status; VE values and locks stay");
        resetProgress.addActionListener(e -> resetProgress(true));
        pieBox.setToolTipText("Show tune progress: a pie in each VE cell, full when it has enough data");
        barBox.setToolTipText("Show VE change: a bar in each VE cell, up or down by how far the autotuner moved it");
        for (JToggleButton t : new JToggleButton[]{pieBox, barBox}) {
            t.setIconTextGap(3);
            t.setMargin(new Insets(2, 3, 2, 3));
        }
        presetBox.setToolTipText("Tuning preset");
        // the closed boxes show short names, the lists the full ones
        presetBox.setRenderer(shortName(presetBox.getRenderer(),
            v -> v == AutotuneSettings.Preset.SAFE_FIRST_DRIVE ? "Safe start" : String.valueOf(v)));
        for (Component c : bars.getComponents()) {
            if (c instanceof AbstractButton) {
                // narrow side margins, so labels fit the equal cells of a narrow plot area
                ((AbstractButton) c).setMargin(new Insets(2, 4, 2, 4));
            }
            if (c instanceof JComponent) {
                ((JComponent) c).setPreferredSize(new Dimension(120, 30));
            }
        }

        // the autotuner's status: text in a frame, in the top-right corner, nowhere else
        status.setFont(status.getFont().deriveFont(Font.BOLD));
        status.setHorizontalAlignment(SwingConstants.CENTER);
        JPanel frame = new JPanel(new BorderLayout());
        frame.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(TuningStyle.cardBorder()), BorderFactory.createEmptyBorder(4, 10, 4, 10)));
        frame.add(status);
        frame.setPreferredSize(new Dimension(SIDE_WIDTH, 66));
        JPanel corner = new JPanel(new BorderLayout(0, 4));
        corner.add(frame, BorderLayout.CENTER);
        corner.add(tableBox, BorderLayout.SOUTH);
        tableBox.setVisible(false);
        tableBox.setToolTipText("VE table being tuned");

        JPanel header = new JPanel(new BorderLayout(10, 0));
        header.add(bars, BorderLayout.CENTER);
        header.add(corner, BorderLayout.EAST);

        // λ (or AFR) vs target and the VE error are drawn in the chart's top-right corner
        // the chart as wide as the table under it; the condition lights head the right-hand column
        chart.setPreferredSize(new Dimension(600, 130));
        JPanel upper = new JPanel(new BorderLayout());
        // a show / hide button above the graph, remembered between sessions
        chartToggle = collapser("Mixture graph", chart, "showChart");
        upper.add(chartToggle, BorderLayout.NORTH);
        upper.add(chart);

        JPanel centre = new JPanel(new BorderLayout(0, 6));
        centre.add(upper, BorderLayout.NORTH);
        tableSlot.add(grid, "grid");
        centre.add(tableSlot, BorderLayout.CENTER);

        JScrollPane sideScroll = new JScrollPane(side, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        sideScroll.setPreferredSize(new Dimension(SIDE_WIDTH, 400));
        sideScroll.setBorder(BorderFactory.createEmptyBorder());

        JPanel live = new JPanel(new BorderLayout(8, 6));
        live.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        live.add(header, BorderLayout.NORTH);
        live.add(centre);
        live.add(sideScroll, BorderLayout.EAST);

        start.addItemListener(e -> {
            updateRunState();
            if (session != null && !start.isSelected()) {
                afterPause();
            }
            start.setText(start.isSelected() ? "Pause" : "Start tuning");
        });
        // VE colours only; the pie and the bar carry the tuning state
        grid.setColours(VeGridView.Colours.VE);
        java.util.prefs.Preferences glyphPrefs = java.util.prefs.Preferences.userNodeForPackage(VeAutotunePane.class)
            .node("veAutotune");
        pieBox.setSelected(glyphPrefs.getBoolean("showPie", true));
        barBox.setSelected(glyphPrefs.getBoolean("showBar", true));
        marks.setShowPie(pieBox.isSelected());
        marks.setShowBar(barBox.isSelected());
        pieBox.addActionListener(e -> {
            marks.setShowPie(pieBox.isSelected());
            glyphPrefs.putBoolean("showPie", pieBox.isSelected());
            repaintTables();
        });
        barBox.addActionListener(e -> {
            marks.setShowBar(barBox.isSelected());
            glyphPrefs.putBoolean("showBar", barBox.isSelected());
            repaintTables();
        });
        tableBox.addActionListener(e -> {
            if (!configuring && !cylinders.isEmpty()) {
                int i = tableBox.getSelectedIndex();
                if (i >= 0 && i < cylinders.size() && cylinders.get(i) != shownCylinder) {
                    show(cylinders.get(i));
                }
                return;
            }
            if (!configuring && tableBox.getSelectedIndex() >= 0 && tableBox.getSelectedIndex() < maps.size()
                && maps.get(tableBox.getSelectedIndex()) != map) {
                saveSession();
                openMap(maps.get(tableBox.getSelectedIndex()));
            }
        });
        tableMenu.addActionListener(e -> tableMenu().show(tableMenu, 0, tableMenu.getHeight()));
        revert.addActionListener(e -> {
            if (session != null && confirm("Revert the whole VE table to its values at the start of this session?")) {
                session.learner().revertAll(now());
                logLine("Reverted the VE table to the session start (undoable)");
            }
        });
        burn.addActionListener(e -> burnToFlash());
        demo.addActionListener(e -> {
            if (demo.isSelected()) {
                startDemo();
            } else {
                stopDemo();
            }
            showTableCard();
        });
        presetBox.addActionListener(e -> {
            if (configuring) {
                return;
            }
            AutotuneSettings s = settings.copy();
            s.applyPreset((AutotuneSettings.Preset) presetBox.getSelectedItem());
            applySettings(s);
        });
        grid.setActions(new VeGridView.Actions() {
            @Override
            public void doubleClicked(int r, int c) {
                List<int[]> one = Collections.singletonList(new int[]{r, c});
                if (grid.shown() == VeGridView.Show.VE) {
                    setValueDialog(one);
                }
            }

            @Override
            public void popup(MouseEvent e, List<int[]> selection) {
                cellMenu(selection).show(grid, e.getX(), e.getY());
            }

            @Override
            public void selectionChanged(List<int[]> selection) {
                side.refresh();
            }
        });
        return live;
    }

    // ------------------------------------------------------------------ tick: connection, samples, writes

    /** Test clock in seconds; null for the real one */
    private java.util.function.DoubleSupplier testClock;

    private double now() {
        return testClock != null ? testClock.getAsDouble() : (System.nanoTime() - startNanos) / 1e9;
    }

    void setClockForTests(java.util.function.DoubleSupplier clock) {
        testClock = clock;
    }

    /** One live frame as from the ECU: learned by every cylinder, then each table written at once. */
    void feedForTests(Map<String, Double> frame) {
        process(frame);
        lastWriteMs = 0;
        maybeWrite(context.getCurrentConfigurationImage());
        for (Cylinder c : hiddenCylinders()) {
            lastWriteMs = 0;
            writeHidden(c);
        }
    }

    void startTuningForTests() {
        start.setSelected(true);
    }

    void tick() {
        if (demo.isSelected()) {
            tickDemo();
            return;
        }
        BinaryProtocol bp = context.getBinaryProtocol();
        IniFileModel model = context.iniFileState.getIniFileModel();
        ConfigurationImage image = context.getCurrentConfigurationImage();
        if (bp != protocol || model != ini) {
            saveSession();
            unsubscribe();
            protocol = bp;
            ini = model;
            configure(image);
        } else if (session == null && image != null && ini != null) {
            configure(image);
        } else if (session != null && image != null) {
            checkExternalChange(image);
            checkTargetChange(image);
            for (Cylinder c : hiddenCylinders()) {
                checkHiddenExternalChange(c, image);
            }
        }
        readMixtureUnit(image);
        updateCards();
        if (session == null) {
            return;
        }
        online = !context.isOfflineMode() && bp != null && !bp.isClosed();
        if (!online) {
            unsubscribe();
            if (start.isSelected()) {
                start.setSelected(false);
            }
            start.setEnabled(false);
            status.setText(context.isOfflineMode() ? "Offline: connect to tune, or try the Simulator" : "Waiting for the ECU");
            repaintThrottled();
            return;
        }
        start.setEnabled(roles.missingRequired().isEmpty());
        subscribe();
        Map<String, Double> frame = pending.getAndSet(null);
        if (frame != null) {
            lastFrameMs = System.currentTimeMillis();
            process(frame);
        } else if (System.currentTimeMillis() - lastFrameMs > LiveChannelFeed.STALE_MILLIS) {
            status.setText("Waiting for live data");
        }
        maybeWrite(image);
        for (Cylinder c : hiddenCylinders()) {
            writeHidden(c);
        }
        periodic();
        repaintThrottled();
    }

    private void process(Map<String, Double> frame) {
        lastFrame = frame;
        double t = now();
        Sample s = new Sample(t, frame, roles);
        session.process(s);
        for (Cylinder c : hiddenCylinders()) {
            c.session.process(new Sample(t, frame, c.roles));
        }
        updateCards();
        settingsTabs.live(frame);
    }

    private void periodic() {
        long t = System.currentTimeMillis();
        if (t - lastSaveMs > SAVE_MS) {
            lastSaveMs = t;
            saveSession();
        }
        if (autoUpdateOptions != null && session != autoUpdateSession) {
            // a new session (another table, the simulator started or stopped): the old options no longer apply
            stopAutoUpdate("Autofill auto-update stopped: the session changed");
        }
        if (autoUpdateOptions != null && t - lastAutoUpdateMs >= autoUpdateSeconds() * 1000L) {
            lastAutoUpdateMs = t;
            Autofill.Result res = new Autofill(session.learner(), session.settings()).run(autoUpdateOptions);
            lastAutoUpdateCells = res.values.size();
            lastAutoUpdateAt = t;
            if (!res.values.isEmpty()) {
                Autofill.accept(session.learner(), res, now());
                logLine("Autofill updated " + res.values.size() + " cells");
            }
        }
        refreshAutofillButton();
        fillDelayTableWhenCovered();
        while (warningsShown < session.warnings().size()) {
            logLine("⚠ " + session.warnings().get(warningsShown++));
            if (!windows.containsKey("Log") || !windows.get("Log").isVisible()) {
                unreadWarnings++;
                refreshLogButton();
            }
        }
    }

    private void repaintThrottled() {
        long t = System.currentTimeMillis();
        if (t - lastPaintMs < 100) {
            return;
        }
        lastPaintMs = t;
        updateStatus();
        repaintTables();
        chart.repaint();
        lights.update(session == null ? null : session.lastReason(),
            session == null ? Collections.emptySet() : session.filter().activeConditions(),
            session == null ? Collections.emptyList() : session.filter().blockingFilters(),
            session != null && session.isRunning());
        side.refresh();
    }

    private void updateStatus() {
        if (session == null || (!online && simulator == null)) {
            return;
        }
        DelayTester tester = session.delayTester();
        if (!session.isRunning()) {
            status.setText(unburnedChanges > 0 ? "Paused · unburned changes" : "Ready");
            status.setForeground(AutotunePalette.text());
        } else if (tester != null && tester.isStepping()) {
            status.setText("● DELAY TEST");
            status.setForeground(new Color(0x00897b)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        } else if (delayTuning && !start.isSelected()) {
            status.setText("Delay tuner: " + (tester == null ? "" : tester.status()));
            status.setForeground(new Color(0x00897b)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        } else if (session.lastReason() == null) {
            status.setText("● LEARNING");
            status.setForeground(new Color(0x2e7d32)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        } else {
            java.util.List<String> blocking = session.filter().blockingFilters();
            status.setText("Not learning: " + (session.lastReason() == ExclusionFilter.Reason.FILTER && !blocking.isEmpty()
                ? "filter " + String.join(", ", blocking) : session.lastReason().label));
            status.setForeground(session.lastReason().colour.darker());
        }
        if (session.learner().isLeanAlarm()) {
            status.setText(status.getText() + " · LEAN ALARM");
            status.setForeground(new Color(0xc62828)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        }
        burn.setForeground(unburnedChanges > 0 ? new Color(0xe65100) : null); // [tag:fixed_color] status/data colour with the same meaning in every theme
    }

    /** The VE values this session wants in the ECU right now: learned values with any delay test step on top. */
    private double[][] desired() {
        VeLearner l = session.learner();
        DelayTester tester = session.delayTester();
        double[][] v = l.values();
        for (int r = 0; r < l.rows; r++) {
            for (int c = 0; c < l.cols; c++) {
                double m = tester == null ? 1 : tester.multiplier(r, c);
                v[r][c] = quantize(v[r][c] * m);
            }
        }
        return v;
    }

    private double quantize(double v) {
        return floatTable || quantum <= 0 ? v : Math.round(v / quantum) * quantum;
    }

    private void maybeWrite(ConfigurationImage image) {
        if (session == null || image == null) {
            return;
        }
        boolean stepChange = session.delayTester() != null && session.delayTester().hasOverride() != hasOverride(written);
        long t = System.currentTimeMillis();
        if (session.learner().version() == writtenVersion && !stepChange) {
            return;
        }
        if (!stepChange && t - lastWriteMs < WRITE_MS) {
            return;
        }
        double[][] want = desired();
        List<int[]> diff = new ArrayList<>();
        for (int r = 0; r < want.length; r++) {
            for (int c = 0; c < want[0].length; c++) {
                if (Math.abs(want[r][c] - written[r][c]) > tolerance()) {
                    diff.add(new int[]{r, c});
                }
            }
        }
        writtenVersion = session.learner().version();
        if (diff.isEmpty()) {
            return;
        }
        ArrayIniField field = veGrid.field;
        boolean ok = context.applyTuneEdit(img -> {
            for (int[] rc : diff) {
                ConfigurationImage.setScalarValue(img.getByteBuffer(field.getOffset(rc[0], rc[1]),
                        field.getType().getStorageSize()), field.getType(), Double.toString(want[rc[0]][rc[1]]),
                    Field.NO_BIT_OFFSET, field.getMultiplier(), 0);
            }
        });
        lastWriteMs = t;
        if (ok) {
            for (int[] rc : diff) {
                written[rc[0]][rc[1]] = want[rc[0]][rc[1]];
            }
            if (session.delayTester() != null) {
                session.delayTester().markApplied(now());
            }
            if (session.delayTester() == null || !session.delayTester().hasOverride()) {
                unburnedChanges += diff.size();
            }
        } else {
            status.setText("Tuning is unavailable for edits");
        }
    }

    private boolean hasOverride(double[][] w) {
        return session.delayTester() != null && w != null && session.delayTester().hasOverride();
    }

    private double tolerance() {
        return floatTable ? 1e-4 : quantum / 2 + 1e-9;
    }

    /** The tune's VE table changed outside the autotuner (hand edit, tune load): take it over. */
    private void checkExternalChange(ConfigurationImage image) {
        double[][] now;
        try {
            now = read(veGrid.field, image);
        } catch (RuntimeException e) {
            return;
        }
        boolean differs = false;
        for (int r = 0; r < now.length && !differs; r++) {
            for (int c = 0; c < now[0].length; c++) {
                if (Math.abs(now[r][c] - written[r][c]) > tolerance()) {
                    differs = true;
                    break;
                }
            }
        }
        if (differs && (session.delayTester() == null || !session.delayTester().hasOverride())) {
            session.learner().adoptExternalValues(now);
            written = now;
            writtenVersion = session.learner().version();
            logLine("VE table changed outside the autotuner; took the new values, kept the statistics");
        }
    }

    private static double[][] read(ArrayIniField field, ConfigurationImage image) {
        Double[][] d = com.opensr5.ConfigurationImageGetterSetter.getArrayValues(field, image);
        double[][] v = new double[d.length][d[0].length];
        for (int r = 0; r < d.length; r++) {
            for (int c = 0; c < d[0].length; c++) {
                v[r][c] = d[r][c];
            }
        }
        return v;
    }

    /** The target table was edited (on this page or elsewhere): the learner aims for the new values. */
    private void checkTargetChange(ConfigurationImage image) {
        long t = System.currentTimeMillis();
        if (targetGrid == null || targetValues == null || t - lastTargetCheckMs < 1000) {
            return;
        }
        lastTargetCheckMs = t;
        double[][] now;
        try {
            now = read(targetGrid.field, image);
        } catch (RuntimeException e) {
            return;
        }
        if (now.length != targetValues.length || now[0].length != targetValues[0].length) {
            return;
        }
        boolean changed = false;
        for (int r = 0; r < now.length; r++) {
            for (int c = 0; c < now[0].length; c++) {
                if (now[r][c] != targetValues[r][c]) {
                    targetValues[r][c] = now[r][c];
                    changed = true;
                }
            }
        }
        if (changed) {
            logLine("Target table changed; learning towards the new targets");
        }
    }

    // ------------------------------------------------------------------ page and tables

    /**
     * {VE table, target table} the page shows: the map being tuned, else the INI's first VE analysis map
     * that is active in {@code image}, else its first; nulls without any.
     */
    static String[] tableIds(VeAutotunePane pane, IniFileModel ini, ConfigurationImage image) {
        if (pane != null && pane.map != null && pane.ini == ini && pane.simulator == null) {
            return new String[]{pane.map.getTableName(), pane.map.getLambdaTargetTableName()};
        }
        List<VeAnalyzeMap> all = ini == null ? null : ini.getVeAnalyzeMaps();
        if (all == null || all.isEmpty()) {
            return new String[]{null, null};
        }
        VeAnalyzeMap chosen = all.get(0);
        for (VeAnalyzeMap m : all) {
            try {
                if (image != null && Boolean.TRUE.equals(ExpressionEvaluator.evaluateBooleanExpression(m.getActiveCondition(), ini, image))) {
                    chosen = m;
                    break;
                }
            } catch (RuntimeException ignored) {
                // a condition the evaluator cannot read keeps the first map
            }
        }
        return new String[]{chosen.getTableName(), chosen.getLambdaTargetTableName()};
    }

    LambdaChart chartForTests() {
        return chart;
    }

    void resetMixtureUnitCheckForTests() {
        lastUnitCheckMs = 0;
    }

    TuningTableView simViewForTests() {
        return simView;
    }

    void refreshSimulatorTableForTests() {
        lastSimWriteMs = 0;
        refreshSimulatorTable();
    }

    TuningTableView veViewForTests() {
        return veView;
    }

    boolean showsTables(String[] ids) {
        return shownIds != null && Arrays.equals(shownIds, ids);
    }

    /**
     * Takes the page's table editors: the VE table gets the autotuner's marks and cell menu. Either may be
     * null (no such table); then the autotuner's own grid shows instead.
     *
     * @param rebuild redraws the page, for when the autotuner moves to another table
     */
    void attachTables(String[] ids, TuningTableView ve, JComponent veContent, TuningTableView target,
                      JComponent targetContent, Runnable rebuild) {
        if (hasVeCard) {
            tableSlot.removeAll();
            tableSlot.add(grid, "grid");
        }
        shownIds = ids.clone();
        rebuildPage = rebuild;
        veView = veContent == null ? null : ve;
        hasVeCard = veView != null;
        if (hasVeCard) {
            veView.setCellDecorator(marks);
            veView.setCellMenu(this::cellMenu);
            veView.addToolbarButtons(lockButtons());
            tableSlot.add(veContent, "ve");
        }
        showTableCard();
    }

    /** The simulator's table or the ECU's VE table, both in Tuning's editor; the grid only without either. */
    private void showTableCard() {
        String card = demo.isSelected() && simView != null ? "sim" : hasVeCard ? "ve" : "grid";
        tableCards.show(tableSlot, card);
        tableSlot.revalidate();
        tableSlot.repaint();
    }

    /** The editor showing now, or null while only the grid shows. */
    private TuningTableView activeView() {
        if (demo.isSelected()) {
            return simView;
        }
        return hasVeCard ? veView : null;
    }

    /** Lock, Unlock and Lock tuned for one editor's toolbar; they act on that editor's selection. */
    private AbstractButton[] lockButtons() {
        JButton lock = new JButton("Lock");
        lock.setToolTipText("The autotuner never changes the selected cells; you still can");
        lock.addActionListener(e -> {
            if (session != null) {
                session.learner().setLocked(selection(), true);
                repaintTables();
            }
        });
        JButton unlock = new JButton("Unlock");
        unlock.setToolTipText("The autotuner may change the selected cells again");
        unlock.addActionListener(e -> {
            if (session != null) {
                session.learner().setLocked(selection(), false);
                repaintTables();
            }
        });
        JButton tuned = new JButton("Lock tuned");
        tuned.setToolTipText("Locks every cell the autotuner has finished");
        tuned.addActionListener(e -> {
            if (session != null) {
                logLine("Locked " + session.learner().lockTuned() + " tuned cells");
                repaintTables();
            }
        });
        return new AbstractButton[]{lock, unlock, tuned};
    }

    /** The simulator's table in the editor: the learner's values, the autotuner's marks and tools. */
    private void showSimulatorTable() {
        if (simView != null) {
            tableSlot.remove(simView.getContent());
        }
        VeLearner l = session.learner();
        simTable = new SimulatorVeTable(l.rpmAxis, l.loadAxis, l.values());
        simView = new TuningTableView("Simulator VE", false, new com.rusefi.core.preferences.storage.Node());
        simView.displayTable(simTable.ini, SimulatorVeTable.TABLE, simTable.image);
        simView.setCellDecorator(marks);
        simView.setCellMenu(this::cellMenu);
        simView.addToolbarButtons(lockButtons());
        // a hand edit in the editor: the learner takes the values, as for an edit of the ECU's table
        simView.setOnEdit(() -> {
            if (session != null && simTable != null) {
                session.learner().adoptExternalValues(simTable.read());
                logLine("Simulator VE edited by hand; took the new values, kept the statistics");
            }
        });
        tableSlot.add(simView.getContent(), "sim");
        lastSimWriteMs = 0;
    }

    /** The learner's latest values into the simulator's editor, a few times a second. */
    private void refreshSimulatorTable() {
        long t = System.currentTimeMillis();
        if (simTable == null || simView == null || t - lastSimWriteMs < 250) {
            return;
        }
        lastSimWriteMs = t;
        if (simTable.write(session.learner().values())) {
            simView.refreshValues();
        }
    }

    private void hideSimulatorTable() {
        if (simView != null) {
            tableSlot.remove(simView.getContent());
        }
        simView = null;
        simTable = null;
    }

    private boolean editorShown() {
        return activeView() != null;
    }

    /** The selected cells, {row, column} of the VE table, in whichever view shows it. */
    List<int[]> selection() {
        return editorShown() ? activeView().getSelectedStoredCells() : grid.selection();
    }

    private void selectAll() {
        if (editorShown()) {
            activeView().selectAllCells();
        } else {
            grid.selectAll();
        }
    }

    private void setPreview(Map<int[], Double> values, double[][] plusMinus) {
        grid.setPreview(values, plusMinus);
        marks.setPreview(values, plusMinus);
        repaintTables();
    }

    private void setGridSession(AutotuneSession s, double[][] target) {
        grid.setSession(s, target);
        marks.setSession(s);
        repaintTables();
    }

    /** Frames the cells of one status in the table, or none. */
    void highlightGroup(VeLearner.Status status) {
        if (marks.highlight() != status) {
            marks.setHighlight(status);
            repaintTables();
        }
    }

    private void repaintTables() {
        grid.repaint();
        if (veView != null) {
            veView.repaintCells();
        }
        if (simView != null) {
            simView.repaintCells();
        }
    }

    // ------------------------------------------------------------------ configure

    private void configure(ConfigurationImage image) {
        configuring = true;
        try {
            session = null;
            maps = new ArrayList<>();
            tableBox.removeAllItems();
            if (ini == null || image == null) {
                status.setText("Waiting for a tune");
                setGridSession(null, null);
                return;
            }
            Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (VeAnalyzeMap m : ini.getVeAnalyzeMaps()) {
                if (Boolean.TRUE.equals(ExpressionEvaluator.evaluateBooleanExpression(m.getActiveCondition(), ini, image))
                    && seen.add(m.getTableName())) {
                    maps.add(m);
                }
            }
            if (maps.isEmpty()) {
                status.setText("No active VE analysis maps in this tune");
                setGridSession(null, null);
                return;
            }
            cylinders.clear();
            shownCylinder = null;
            List<Cylinder> twin = frontRearCylinders(image);
            if (twin == null) {
                for (VeAnalyzeMap m : maps) {
                    tableBox.addItem(m.getTableName());
                }
                tableBox.setVisible(maps.size() > 1);
            } else {
                cylinders.addAll(twin);
            }
        } finally {
            configuring = false;
        }
        if (cylinders.isEmpty()) {
            openMap(maps.get(0));
            return;
        }
        // every cylinder's table opens and is kept; the first one shows
        for (Cylinder c : cylinders) {
            openMap(c.map);
            if (session == null) {
                cylinders.clear();
                return;
            }
            capture(c);
        }
        configuring = true;
        for (Cylinder c : cylinders) {
            tableBox.addItem(c.toString());
        }
        tableBox.setVisible(true);
        tableBox.setToolTipText("Front / rear: each cylinder's VE table learns from its own wideband at the same time; pick the one to show");
        configuring = false;
        show(cylinders.get(0));
        logLine("Front / rear mode: " + cylinders.size() + " VE tables, each learned from its own wideband");
    }

    /**
     * [tag:front_rear_cylinders] Front / rear mode when the tune has two cylinders on two fuel banks
     * ({@code cylinderBankSelect}) and the INI offers a VE table for each bank: a map's bank is the trailing number of its
     * lambda channel ({@code veAnalyzeAfrLambda2} is bank 2, none is bank 1). Null when that is not the set-up.
     */
    List<Cylinder> frontRearCylinders(ConfigurationImage image) {
        if (maps.size() < 2) {
            return null;
        }
        Double count = numberOrNull("cylindersCount", image);
        Double b1 = numberOrNull("cylinderBankSelect1", image), b2 = numberOrNull("cylinderBankSelect2", image);
        if (count == null || Math.round(count) != 2 || b1 == null || b2 == null || Math.round(b1) == Math.round(b2)) {
            return null;
        }
        long[] bankOf = {Math.round(b1), Math.round(b2)};
        List<Cylinder> out = new ArrayList<>();
        for (int cyl = 1; cyl <= 2; cyl++) {
            VeAnalyzeMap found = null;
            for (VeAnalyzeMap m : maps) {
                if (mapBank(m) == bankOf[cyl - 1]) {
                    found = m;
                    break;
                }
            }
            if (found == null) {
                return null;
            }
            String title = tableTitle(found.getTableName(), image);
            String lower = title.toLowerCase(Locale.ROOT);
            String name = lower.contains("front") ? "Front" : lower.contains("rear") ? "Rear" : "Cylinder " + cyl;
            Cylinder c = new Cylinder(name, cyl, (int) bankOf[cyl - 1]);
            c.map = found;
            out.add(c);
        }
        return out.get(0).map == out.get(1).map ? null : out;
    }

    /** The fuel bank a map's wideband reads: the trailing number of its lambda channel, 1 without one. */
    static int mapBank(VeAnalyzeMap m) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(\\d+)$").matcher(String.valueOf(m.getLambdaChannel()));
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 1;
    }

    private String tableTitle(String tableName, ConfigurationImage image) {
        try {
            return new VeAutotune.Grid(ini, image, tableName).title;
        } catch (RuntimeException e) {
            return tableName;
        }
    }

    private Double numberOrNull(String expr, ConfigurationImage image) {
        if (ini == null || !ini.findIniField(expr).isPresent()) {
            return null;
        }
        try {
            Double v = ExpressionEvaluator.evaluateNumericExpression(expr, ini, image);
            return v == null || !Double.isFinite(v) ? null : v;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Keeps the page's current table, learner and write state in c. */
    private void capture(Cylinder c) {
        c.map = map;
        c.veGrid = veGrid;
        c.targetGrid = targetGrid;
        c.written = written;
        c.targetValues = targetValues;
        c.targetShown = targetShownCurrent;
        c.quantum = quantum;
        c.floatTable = floatTable;
        c.roles = roles;
        c.session = session;
        c.writtenVersion = writtenVersion;
    }

    /** Puts cylinder c on screen; the one shown before goes on learning in the background. */
    private void show(Cylinder c) {
        if (shownCylinder != null && shownCylinder != c) {
            capture(shownCylinder);
        }
        shownCylinder = c;
        map = c.map;
        veGrid = c.veGrid;
        targetGrid = c.targetGrid;
        written = c.written;
        targetValues = c.targetValues;
        targetShownCurrent = c.targetShown;
        quantum = c.quantum;
        floatTable = c.floatTable;
        roles = c.roles;
        session = c.session;
        writtenVersion = c.writtenVersion;
        setGridSession(session, targetShownCurrent);
        chart.setSession(session);
        settingsTabs.load(settings, roles, ini == null ? Collections.emptySet() : ini.getAllOutputChannels().keySet());
        updateRunState();
        unsubscribe();
        if (rebuildPage != null && shownIds != null
            && !showsTables(new String[]{map.getTableName(), map.getLambdaTargetTableName()})) {
            rebuildPage.run();
        }
    }

    /** The cylinders learning in the background (all but the one on screen). */
    private List<Cylinder> hiddenCylinders() {
        List<Cylinder> out = new ArrayList<>();
        if (simulator != null) {
            // the simulator runs a session of its own
            return out;
        }
        for (Cylinder c : cylinders) {
            if (c != shownCylinder) {
                out.add(c);
            }
        }
        return out;
    }

    /** A background cylinder's learned table into the tune, as for the shown one (no delay tests there). */
    private void writeHidden(Cylinder c) {
        VeLearner l = c.session.learner();
        long t = System.currentTimeMillis();
        if (l.version() == c.writtenVersion || t - lastWriteMs < WRITE_MS / 2) {
            return;
        }
        double[][] want = l.values();
        List<int[]> diff = new ArrayList<>();
        for (int r = 0; r < want.length; r++) {
            for (int col = 0; col < want[0].length; col++) {
                if (!c.floatTable && c.quantum > 0) {
                    want[r][col] = Math.round(want[r][col] / c.quantum) * c.quantum;
                }
                if (Math.abs(want[r][col] - c.written[r][col]) > c.tolerance()) {
                    diff.add(new int[]{r, col});
                }
            }
        }
        c.writtenVersion = l.version();
        if (diff.isEmpty()) {
            return;
        }
        ArrayIniField field = c.veGrid.field;
        boolean ok = context.applyTuneEdit(img -> {
            for (int[] rc : diff) {
                ConfigurationImage.setScalarValue(img.getByteBuffer(field.getOffset(rc[0], rc[1]),
                        field.getType().getStorageSize()), field.getType(), Double.toString(want[rc[0]][rc[1]]),
                    Field.NO_BIT_OFFSET, field.getMultiplier(), 0);
            }
        });
        if (ok) {
            for (int[] rc : diff) {
                c.written[rc[0]][rc[1]] = want[rc[0]][rc[1]];
            }
            unburnedChanges += diff.size();
        }
    }

    /** A background cylinder's table changed outside the autotuner: take it over, as for the shown one. */
    private void checkHiddenExternalChange(Cylinder c, ConfigurationImage image) {
        double[][] now;
        try {
            now = read(c.veGrid.field, image);
        } catch (RuntimeException e) {
            return;
        }
        for (int r = 0; r < now.length; r++) {
            for (int col = 0; col < now[0].length; col++) {
                if (Math.abs(now[r][col] - c.written[r][col]) > c.tolerance()) {
                    c.session.learner().adoptExternalValues(now);
                    c.written = now;
                    c.writtenVersion = c.session.learner().version();
                    logLine(c.name + " VE table changed outside the autotuner; took the new values");
                    return;
                }
            }
        }
    }

    List<Cylinder> cylindersForTests() {
        return cylinders;
    }

    void showCylinderForTests(int index) {
        tableBox.setSelectedIndex(index);
    }

    private void openMap(VeAnalyzeMap m) {
        ConfigurationImage image = context.getCurrentConfigurationImage();
        try {
            VeAutotune.Grid ve = new VeAutotune.Grid(ini, image, m.getTableName());
            VeAutotune.Grid target = new VeAutotune.Grid(ini, image, m.getLambdaTargetTableName());
            map = m;
            veGrid = ve;
            targetGrid = target;
            floatTable = ve.field.getType() == FieldType.FLOAT;
            quantum = ve.field.getMultiplier();
            double[] rpmAxis = toArray(ve.x), loadAxis = toArray(ve.y);
            double[][] values = read(ve.field, image);
            written = com.rusefi.ui.widgets.tune.autotune.Grids.copy(values);
            Set<String> channels = ini.getAllOutputChannels().keySet();
            Roles r = Roles.auto(ve.xChannel, ve.yChannel, m.getLambdaChannel(), m.getEgoCorrectionChannel(), channels);
            if (m.getLambdaChannel() != null && m.getLambdaChannel().toLowerCase(Locale.ROOT).contains("afr")) {
                r.setLambdaAfr(true, 14.7);
            }
            SessionStore.Saved saved = store.load(ini.getSignature(), m.getTableName());
            if (saved != null && saved.settings != null) {
                settings = saved.settings;
                for (Map.Entry<String, String> e : saved.roles.entrySet()) {
                    try {
                        r.set(Roles.Role.valueOf(e.getKey()), e.getValue());
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                r.setLambdaAfr(saved.lambdaAfr, 14.7);
            }
            double vmin = number(ve.field.getMin(), image, 0), vmax = number(ve.field.getMax(), image, 1000);
            VeLearner learner = new VeLearner(rpmAxis, loadAxis, values, vmin, vmax, settings);
            double[] tx = toArray(target.x), ty = toArray(target.y);
            double[][] tv = toGrid(target.values);
            targetValues = tv;
            String txc = target.xChannel, tyc = target.yChannel;
            AutotuneSession.TargetLookup lookup = s -> {
                double x = s.named(txc), y = s.named(tyc);
                return Double.isFinite(x) && Double.isFinite(y) ? r.isLambdaAfr()
                    ? com.rusefi.ui.widgets.tune.autotune.Grids.interpolate(tx, ty, tv, x, y) / 14.7
                    : com.rusefi.ui.widgets.tune.autotune.Grids.interpolate(tx, ty, tv, x, y) : Double.NaN;
            };
            roles = r;
            session = new AutotuneSession(r, settings, learner, lookup);
            session.setDelayTester(new DelayTester(rpmAxis, loadAxis));
            setupIniFilters();
            // the mapping, settings and delay table carry over; learning always starts fresh from the table
            if (saved != null && saved.delayTable != null) {
                session.delay().acceptTable(saved.delayTable, saved.delayLag,
                    saved.delaySource == null ? "Measured table" : saved.delaySource);
            }
            double[][] targetShown = new double[loadAxis.length][rpmAxis.length];
            for (int i = 0; i < loadAxis.length; i++) {
                for (int j = 0; j < rpmAxis.length; j++) {
                    targetShown[i][j] = com.rusefi.ui.widgets.tune.autotune.Grids.interpolate(tx, ty, tv, rpmAxis[j], loadAxis[i])
                        / (r.isLambdaAfr() ? 14.7 : 1);
                }
            }
            targetShownCurrent = targetShown;
            setGridSession(session, targetShown);
            chart.setSession(session);
            settingsTabs.load(settings, r, channels);
            configuring = true;
            presetBox.setSelectedItem(settings.preset);
            configuring = false;
            writtenVersion = learner.version();
            unburnedChanges = 0;
            String missing = r.missingRequired();
            status.setText(missing.isEmpty() ? "Ready" : "Map these signals first: " + missing);
            logLine("Opened " + ve.title + " (" + rpmAxis.length + "×" + loadAxis.length + "), lambda " + m.getLambdaChannel()
                + ", target " + m.getLambdaTargetTableName());
            if (rebuildPage != null && shownIds != null
                && !showsTables(new String[]{m.getTableName(), m.getLambdaTargetTableName()})) {
                rebuildPage.run();
            }
        } catch (RuntimeException ex) {
            session = null;
            setGridSession(null, null);
            status.setText("VE autotune unavailable — " + ex.getMessage());
        }
        unsubscribe();
    }

    private double number(String expr, ConfigurationImage image, double fallback) {
        try {
            Double v = ExpressionEvaluator.evaluateNumericExpression(expr, ini, image);
            return v == null || !Double.isFinite(v) ? fallback : v;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static double[] toArray(Double[] v) {
        double[] out = new double[v.length];
        for (int i = 0; i < v.length; i++) {
            out[i] = v[i];
        }
        return out;
    }

    private static double[][] toGrid(Double[][] v) {
        double[][] out = new double[v.length][];
        for (int i = 0; i < v.length; i++) {
            out[i] = toArray(v[i]);
        }
        return out;
    }

    /**
     * The INI's VeAnalyze filters as rows of the filter list [tag:filter_list], with the state they had last time.
     * Filters on the RPM or lambda channel are left out: the RPM and Mixture formulas cover them.
     */
    private void setupIniFilters() {
        settings.customFilters.removeIf(f -> f.source == CustomFilter.Source.INI);
        String rpmChannel = roles.get(Roles.Role.RPM), lambdaChannel = roles.get(Roles.Role.LAMBDA);
        List<CustomFilter> rows = new ArrayList<>();
        Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (VeAnalyzeFilter f : ini.getVeAnalyzeFilters()) {
            if (f.isStandard() || !seen.add(f.getName())) {
                continue;
            }
            String channel = f.getOutputChannel();
            // the RPM and Mixture formulas cover the INI's filters on those channels
            if (channel.equalsIgnoreCase(String.valueOf(rpmChannel)) || channel.equalsIgnoreCase(String.valueOf(lambdaChannel))) {
                continue;
            }
            try {
                double[] saved = settings.iniFilterOverrides.get(f.getDisplayName());
                CustomFilter c = CustomFilter.ini(f.getDisplayName(), channel, f.getOperator(),
                    saved != null && f.isUserAdjustable() ? saved[1] : f.getDefaultValue(), f.isUserAdjustable(),
                    saved != null ? saved[2] : 0);
                c.enabled = saved == null || saved[0] > 0.5;
                rows.add(c);
            } catch (IllegalArgumentException e) {
                logLine("INI filter " + f.getDisplayName() + " not used: " + e.getMessage());
            }
        }
        // the INI's rows go after the RPM and Mixture formulas, before the user's own
        int at = 0;
        while (at < settings.customFilters.size() && Arrays.asList("RPM", "Mixture").contains(settings.customFilters.get(at).name)) {
            at++;
        }
        settings.customFilters.addAll(at, rows);
        session.settings().customFilters.clear();
        session.settings().customFilters.addAll(settings.customFilters);
    }

    // ------------------------------------------------------------------ subscription

    private Set<String> wantedChannels() {
        Set<String> names = new LinkedHashSet<>(roles.all().values());
        if (targetGrid != null) {
            names.add(targetGrid.xChannel);
            names.add(targetGrid.yChannel);
        }
        // [tag:front_rear_cylinders] the background cylinders' widebands, corrections and target axes too
        for (Cylinder c : hiddenCylinders()) {
            names.addAll(c.roles.all().values());
            names.add(c.targetGrid.xChannel);
            names.add(c.targetGrid.yChannel);
        }
        // the filter list's channels: role aliases or the INI's own channel names
        for (CustomFilter f : settings.customFilters) {
            for (String n : f.expression.split("[^A-Za-z0-9_]+")) {
                String ch = roles.channelFor(n);
                if (ch != null) {
                    names.add(ch);
                } else if (ini != null && ini.getAllOutputChannels().containsKey(n)) {
                    names.add(n);
                }
            }
        }
        names.removeIf(Objects::isNull);
        return names;
    }


    private void subscribe() {
        Set<String> wanted = wantedChannels();
        if (listener != null && wanted.equals(subscribed)) {
            return;
        }
        unsubscribe();
        subscribed.clear();
        subscribed.addAll(wanted);
        AtomicReference<Map<String, Double>> queue = new AtomicReference<>();
        pending = queue;
        String[] names = wanted.toArray(new String[0]);
        SensorCentral sensors = SensorCentral.getInstance();
        // copy only this poll's values on the connection thread; missing channels never fall back to old readings
        listener = sensors.addListener(() -> {
            Map<String, Double> frame = new HashMap<>();
            for (String name : names) {
                frame.put(name, sensors.getOutputChannelMap().getOrDefault(name, Double.NaN));
            }
            queue.set(frame);
        }, new SensorSubscription(names));
    }

    private void unsubscribe() {
        if (listener != null) {
            listener.remove();
            listener = null;
        }
        if (pending == null) {
            pending = new AtomicReference<>();
        }
    }

    // ------------------------------------------------------------------ demo

    /**
     * The simulator always runs a session of its own: the open table's axes and VE (or a generic 16×16 table
     * with a flat VE of 60 without one), a target of λ 1.00 as the simulated engine runs, and the simulator's
     * channels. The tune's session is not touched; it starts again from the tune when the simulator stops.
     */
    private void startDemo() {
        double[] rpm;
        double[] load;
        double[][] startVe;
        AutotuneSettings s;
        if (session != null) {
            VeLearner tuned = session.learner();
            rpm = tuned.rpmAxis.clone();
            load = tuned.loadAxis.clone();
            startVe = tuned.values();
            s = settings.copy();
        } else {
            rpm = new double[16];
            load = new double[16];
            for (int i = 0; i < 16; i++) {
                rpm[i] = 800 + i * 400;
                load[i] = 20 + i * 6;
            }
            startVe = com.rusefi.ui.widgets.tune.autotune.Grids.filled(16, 16, 60);
            s = AutotuneSettings.of(AutotuneSettings.Preset.ROUGH_IN);
        }
        s.tuneMode = AutotuneSettings.TuneMode.VE;
        settings = s;
        delayTuning = false;
        VeLearner l = new VeLearner(rpm, load, startVe, 0, 200, s);
        roles = Roles.auto(EngineSimulator.RPM, EngineSimulator.MAP, EngineSimulator.LAMBDA, null,
            Arrays.asList(EngineSimulator.TPS, EngineSimulator.CLT, EngineSimulator.VSS, EngineSimulator.DFCO,
                EngineSimulator.PW, EngineSimulator.VBATT, EngineSimulator.IAT));
        roles.setLambdaAfr(false, 14.7);
        session = new AutotuneSession(roles, s, l, x -> 1.0);
        session.setDelayTester(new DelayTester(rpm, load));
        setGridSession(session, com.rusefi.ui.widgets.tune.autotune.Grids.filled(load.length, rpm.length, 1.0));
        chart.setSession(session);
        settingsTabs.load(s, roles, new HashSet<>(roles.all().values()));
        configuring = true;
        presetBox.setSelectedItem(s.preset);
        configuring = false;
        delayResultsSeen = 0;
        delayCoverage = 0;
        simulator = new EngineSimulator(rpm, load, EngineSimulator.naShape(rpm, load), 7);
        unsubscribe();
        start.setEnabled(true);
        showSimulatorTable();
        logLine("Simulator demo: hidden true VE peaks near 4500 rpm; delay 0.04 + 9000/(rpm×MAP) s, lag 60 ms. Nothing is written to the ECU.");
    }

    private void stopDemo() {
        simulator = null;
        hideSimulatorTable();
        start.setSelected(false);
        protocol = null;
        ini = null;
        session = null;
        logLine("Simulator demo stopped");
        tick();
    }

    private void tickDemo() {
        if (session == null || simulator == null) {
            return;
        }
        VeLearner l = session.learner();
        DelayTester tester = session.delayTester();
        double[][] v = l.values();
        for (int r = 0; r < l.rows; r++) {
            for (int c = 0; c < l.cols; c++) {
                v[r][c] *= tester == null ? 1 : tester.multiplier(r, c);
            }
        }
        if (tester != null) {
            tester.markApplied(simulator.time() + 0.01);
        }
        for (int i = 0; i < 5; i++) {
            Map<String, Double> m = simulator.step(0.01, (rpm, load) -> com.rusefi.ui.widgets.tune.autotune.Grids.interpolate(l.rpmAxis, l.loadAxis, v, rpm, load), 1.0);
            lastFrame = m;
            session.process(new Sample(simulator.time(), m, roles));
        }
        if (simulator.routeDone()) {
            simulator.newRoute(System.nanoTime());
        }
        refreshSimulatorTable();
        if (simView != null && lastFrame != null) {
            simView.showLivePoint(lastFrame.getOrDefault(EngineSimulator.RPM, Double.NaN),
                lastFrame.getOrDefault(EngineSimulator.MAP, Double.NaN));
        }
        updateCards();
        settingsTabs.live(lastFrame);
        periodic();
        repaintThrottled();
    }

    // ------------------------------------------------------------------ actions

    private void pause() {
        if (start.isSelected()) {
            start.setSelected(false);
        }
        stopDelayTuner();
    }

    private void afterPause() {
        saveSession();
        if (session != null && session.delayTester() != null && !delayTuning) {
            session.delayTester().abort();
        }
    }

    private void applySettings(AutotuneSettings s) {
        settings = s.copy();
        if (session != null) {
            session.setSettings(settings);
        }
        if (session != null) {
            updateRunState();
        }
        configuring = true;
        presetBox.setSelectedItem(settings.preset);
        configuring = false;
        settingsTabs.load(settings, roles == null ? new Roles() : roles, ini == null ? Collections.emptySet() : ini.getAllOutputChannels().keySet());
        unsubscribe();
        logLine("Settings applied (" + settings.preset + ")");
        saveSession();
    }

    private void applyRoles(Roles r) {
        if (session == null) {
            return;
        }
        roles.all().clear();
        roles.all().putAll(r.all());
        roles.setLambdaAfr(r.isLambdaAfr(), 14.7);
        unsubscribe();
        logLine("Mapping saved for this firmware");
        saveSession();
    }

    private void saveSession() {
        if (session == null || ini == null || map == null || simulator != null) {
            return;
        }
        try {
            store.save(ini.getSignature(), map.getTableName(), session);
        } catch (java.io.IOException e) {
            logLine("Could not save the session: " + e.getMessage());
        }
    }

    /** λ (or AFR, as the tune shows it) against its target, and the learner's last VE correction, in the chart. */
    private void updateCards() {
        AutotuneSession.Point p = session == null || session.chart().isEmpty() ? null : session.chart().peekLast();
        boolean afr = tuneShowsAfr;
        double k = afr ? 14.7 : 1;
        chart.setAfr(afr);
        double lam = p == null ? Double.NaN : p.lambda, tgt = p == null ? Double.NaN : p.target;
        String mixture = (afr ? "AFR " : "λ ") + "—";
        Color colour = null;
        if (Double.isFinite(lam)) {
            mixture = String.format(Locale.ROOT, afr ? "AFR %.2f" : "λ %.3f", lam * k);
            if (Double.isFinite(tgt) && tgt > 0) {
                double err = (lam / tgt - 1) * 100;
                mixture += String.format(Locale.ROOT, afr ? "  target %.1f  %+.1f %%" : "  target %.3f  %+.1f %%", tgt * k, err);
                if (err > 5) {
                    colour = new Color(0xef6c00); // [tag:fixed_color] status/data colour with the same meaning in every theme
                } else if (err < -5) {
                    colour = new Color(0x1e88e5); // [tag:fixed_color] status/data colour with the same meaning in every theme
                }
            }
        }
        double f = session == null ? Double.NaN : session.lastFactor();
        String ve = Double.isFinite(f) ? String.format(Locale.ROOT, "VE error %+.1f %%", (f - 1) * 100) : "VE error —";
        chart.setReadouts(mixture, colour, ve);
    }

    /** Whether the tune shows AFR or lambda, from its useLambdaOnInterface; read once a second. */
    private void readMixtureUnit(ConfigurationImage image) {
        long t = System.currentTimeMillis();
        if (ini == null || image == null || t - lastUnitCheckMs < 1000) {
            return;
        }
        lastUnitCheckMs = t;
        boolean afr = ini.findIniField("useLambdaOnInterface").isPresent()
            && number("useLambdaOnInterface", image, 1) < 0.5;
        if (afr != tuneShowsAfr || !unitShown) {
            tuneShowsAfr = afr;
            unitShown = true;
            settingsTabs.setAfrDisplay(afr);
        }
    }

    /** Shows {@code shortName} of the value in the closed box; the open list keeps the full names. */
    private static <T> ListCellRenderer<T> shortName(ListCellRenderer<? super T> base, java.util.function.Function<T, String> shortName) {
        return (list, value, index, selected, focused) -> {
            Component c = base.getListCellRendererComponent(list, value, index, selected, focused);
            if (index < 0 && value != null && c instanceof JLabel) {
                ((JLabel) c).setText(shortName.apply(value));
            }
            return c;
        };
    }

    // ------------------------------------------------------------------ run state and lambda delay

    /**
     * VE learning (Start) and the delay tuner (in the delay window) run independently: the session runs while
     * either does, the tune mode says which, and delay steps are armed only while the delay tuner runs.
     */
    private void updateRunState() {
        if (session == null) {
            return;
        }
        boolean ve = start.isSelected();
        AutotuneSettings.TuneMode mode = delayTuning
            ? (ve ? AutotuneSettings.TuneMode.BOTH : AutotuneSettings.TuneMode.LAMBDA_DELAY)
            : AutotuneSettings.TuneMode.VE;
        if (settings.tuneMode != mode) {
            AutotuneSettings s = settings.copy();
            s.tuneMode = mode;
            settings = s;
            session.setSettings(s);
        }
        session.setRunning(ve || delayTuning);
        if (session.delayTester() != null) {
            session.delayTester().setArmed(delayTuning);
        }
        // the background cylinders learn VE while tuning runs; delay tests stay with the one on screen
        for (Cylinder c : hiddenCylinders()) {
            AutotuneSettings own = settings.copy();
            own.tuneMode = AutotuneSettings.TuneMode.VE;
            c.session.setSettings(own);
            c.session.setRunning(ve);
        }
    }

    /**
     * Delay tests change the mixture suddenly, so the driver agrees once per console session before the
     * first step. The simulator has no car to upset.
     */
    private boolean startDelayTuner() {
        if (session == null || session.delayTester() == null) {
            JOptionPane.showMessageDialog(this, "Open a VE table first: connect to the ECU, or start the Simulator.");
            return false;
        }
        if (simulator == null && !online) {
            JOptionPane.showMessageDialog(this, "The delay tuner needs live data from the ECU.");
            return false;
        }
        if (simulator == null && !roles.missingRequired().isEmpty()) {
            JOptionPane.showMessageDialog(this, "Map these signals first: " + roles.missingRequired());
            return false;
        }
        if (simulator == null && !delayTestingAgreed) {
            String text = String.format(Locale.ROOT, "<html><div style='width:420px'>"
                    + "<b>Lambda delay testing changes the mixture suddenly.</b><br><br>"
                    + "Whenever you hold rpm and load steady for about a second (two below 1500 rpm), the autotuner "
                    + "makes the mixture %.0f %% richer%s for under a second around that point and times the "
                    + "wideband's answer. The car can bog, surge or jump at each step.<br><br>"
                    + "Only test where that is safe: on a dyno or an empty road, never in traffic, and hold "
                    + "light to medium load. Stopping the tuner, a filter (transient, shift, fuel cut) or moving off "
                    + "the point undoes a step at once.<br><br>"
                    + "The delay table fills itself once tested points, their neighbours and the cells between "
                    + "them cover %.0f %% of it.</div></html>",
                settings.stepEnrichPercent,
                settings.stepLean ? String.format(Locale.ROOT, " (or %.0f %% leaner at low load)", settings.stepLeanPercent) : "",
                settings.delayFillCoveragePercent);
            Object[] options = {"Start delay testing", "Cancel"};
            int choice = JOptionPane.showOptionDialog(delayWindow != null && delayWindow.isVisible() ? delayWindow : this,
                text, "Lambda delay testing", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]);
            if (choice != 0) {
                return false;
            }
            delayTestingAgreed = true;
        }
        delayTuning = true;
        updateRunState();
        logLine("Delay tuner on: hold rpm and load steady to test a point");
        return true;
    }

    private void stopDelayTuner() {
        if (!delayTuning) {
            return;
        }
        delayTuning = false;
        updateRunState();
        if (session != null && session.delayTester() != null) {
            session.delayTester().abort();
        }
        logLine("Delay tuner stopped");
        saveSession();
    }

    /** After each new delay result: fill the table once the results cover enough of it. */
    private void fillDelayTableWhenCovered() {
        DelayTester tester = session.delayTester();
        if (tester == null || tester.measuredCount() == delayResultsSeen) {
            return;
        }
        delayResultsSeen = tester.measuredCount();
        if (delayResultsSeen == 0) {
            delayCoverage = 0;
            return;
        }
        DelayTester.Built built = tester.build(settings);
        delayCoverage = built.coverage;
        if (built.coverage * 100 >= settings.delayFillCoveragePercent) {
            useDelayTable(built.deadTime, built.lag, String.format(Locale.ROOT, "Tuner, %d tested cells", built.points),
                built.measured);
            logLine(String.format(Locale.ROOT,
                "Lambda delay table filled from %d tested cells (covers %.0f %%): %.0f ms + %.0f/(rpm×load) s, lag %.0f ms",
                built.points, built.coverage * 100, built.a * 1000, built.b, built.lag * 1000));
        } else {
            logLine(String.format(Locale.ROOT, "Delay: %d tested cells cover %.0f %% of the table (fills at %.0f %%)",
                built.points, built.coverage * 100, settings.delayFillCoveragePercent));
        }
    }

    private boolean fillDelayTableNow() {
        DelayTester tester = session == null ? null : session.delayTester();
        if (tester == null) {
            return false;
        }
        DelayTester.Built built = tester.build(settings);
        Component parent = delayWindow != null && delayWindow.isVisible() ? delayWindow : this;
        if (built.points == 0) {
            JOptionPane.showMessageDialog(parent, "No delay test results yet.");
            return false;
        }
        if (built.coverage * 100 < settings.delayFillCoveragePercent
            && JOptionPane.showConfirmDialog(parent, String.format(Locale.ROOT,
            "The tested points cover only %.0f %% of the table; the rest follows the fitted curve. Fill anyway?",
            built.coverage * 100), "Lambda delay", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            return false;
        }
        useDelayTable(built.deadTime, built.lag, String.format(Locale.ROOT, "Tuner, %d tested cells", built.points), built.measured);
        logLine(String.format(Locale.ROOT, "Lambda delay table filled by hand from %d tested cells (covers %.0f %%)",
            built.points, built.coverage * 100));
        return true;
    }

    /** The learner pairs lambda with the operating point one delay earlier: from now on with this table. */
    private void useDelayTable(double[][] deadTime, double lag, String source, boolean[][] measured) {
        if (session == null) {
            return;
        }
        session.delay().acceptTable(deadTime, lag, source);
        AutotuneSettings s = settings.copy();
        s.useMeasuredDelayTable = true;
        s.delayLag = lag;
        settings = s;
        session.setSettings(s);
        saveSession();
    }

    private void openDelayWindow() {
        if (delayWindow == null) {
            delayWindow = new LambdaDelayWindow(SwingUtilities.getWindowAncestor(this), new LambdaDelayWindow.Host() {
                @Override
                public AutotuneSession session() {
                    return session;
                }

                @Override
                public AutotuneSettings settings() {
                    return settings;
                }

                @Override
                public void applySettings(AutotuneSettings s) {
                    VeAutotunePane.this.applySettings(s);
                }

                @Override
                public void useDelayTable(double[][] deadTime, double lag, String source, boolean[][] measured) {
                    VeAutotunePane.this.useDelayTable(deadTime, lag, source, measured);
                }

                @Override
                public void resetDelayToFormula() {
                    if (session != null) {
                        AutotuneSettings s = settings.copy();
                        s.useMeasuredDelayTable = false;
                        settings = s;
                        session.setSettings(s);
                        session.delay().resetToGeneric(settings);
                        logLine("Lambda delay: back to the generic formula");
                        saveSession();
                    }
                }

                @Override
                public double displacementLiters() {
                    return engineDisplacement();
                }

                @Override
                public int cylinders() {
                    return engineCylinders();
                }

                @Override
                public boolean startDelayTuner() {
                    return VeAutotunePane.this.startDelayTuner();
                }

                @Override
                public void stopDelayTuner() {
                    VeAutotunePane.this.stopDelayTuner();
                }

                @Override
                public boolean isDelayTunerRunning() {
                    return delayTuning;
                }

                @Override
                public boolean fillDelayTableNow() {
                    return VeAutotunePane.this.fillDelayTableNow();
                }

                @Override
                public void clearDelayResults() {
                    if (session != null && session.delayTester() != null && confirm("Clear all lambda delay test results?")) {
                        session.delayTester().clearResults();
                        delayResultsSeen = 0;
                        delayCoverage = 0;
                    }
                }

                @Override
                public double delayCoverage() {
                    return delayCoverage;
                }

                @Override
                public void log(String line) {
                    logLine(line);
                }
            });
        }
        delayWindow.setVisible(true);
        delayWindow.toFront();
    }

    /** The engine's displacement (L) from the tune, for the delay presets; 2 L when the tune has none. */
    private double engineDisplacement() {
        ConfigurationImage image = context.getCurrentConfigurationImage();
        if (ini == null || image == null || !ini.findIniField("displacement").isPresent()) {
            return 2.0;
        }
        double v = number("displacement", image, 2.0);
        return v > 0.05 && v < 20 ? v : 2.0;
    }

    private int engineCylinders() {
        ConfigurationImage image = context.getCurrentConfigurationImage();
        if (ini == null || image == null || !ini.findIniField("cylindersCount").isPresent()) {
            return 4;
        }
        double v = number("cylindersCount", image, 4);
        return v >= 1 && v <= 16 ? (int) Math.round(v) : 4;
    }

    /** One window per name, made on first use and kept, so its state survives closing it. */
    private void openWindow(String name, JComponent content, Dimension size) {
        JDialog w = windows.get(name);
        if (w == null) {
            w = new JDialog(SwingUtilities.getWindowAncestor(this), "VE autotune: " + name, Dialog.ModalityType.MODELESS);
            w.setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);
            w.setContentPane(content);
            w.setSize(size);
            w.setLocationRelativeTo(this);
            windows.put(name, w);
        }
        w.setVisible(true);
        w.toFront();
    }

    /** The Tuning settings window: the tuning form, and the signal mapping as a second tab. */
    private JTabbedPane settingsWindowTabs() {
        if (settingsWindowTabs == null) {
            settingsWindowTabs = new JTabbedPane();
            settingsWindowTabs.addTab("Tuning", settingsTabs.tuning());
            settingsWindowTabs.addTab("Mapping", settingsTabs.mapping());
        }
        return settingsWindowTabs;
    }

    JTable filterTableForTests() {
        return settingsTabs.filterTableForTests();
    }

    JTabbedPane settingsWindowTabsForTests() {
        return settingsWindowTabs();
    }

    private AutotuneSession autoUpdateSession;
    private long lastAutoUpdateAt;
    private int lastAutoUpdateCells = -1;

    int autoUpdateSeconds() {
        return Math.max(10, settings.autofillAutoUpdateSeconds);
    }

    /** Turns Autofill's auto-update on or off; the interval is kept with the settings. */
    void setAutofillAutoUpdate(Autofill.Options o, boolean on, int seconds) {
        boolean was = autoUpdateOptions != null;
        settings.autofillAutoUpdateSeconds = Math.max(10, seconds);
        autoUpdateOptions = on ? o : null;
        autoUpdateSession = on ? session : null;
        lastAutoUpdateMs = System.currentTimeMillis();
        lastAutoUpdateCells = -1;
        if (on != was || on) {
            logLine(on ? "Autofill auto-update every " + interval(autoUpdateSeconds()) : "Autofill auto-update off");
        }
        refreshAutofillButton();
    }

    private void stopAutoUpdate(String why) {
        autoUpdateOptions = null;
        autoUpdateSession = null;
        logLine(why);
        refreshAutofillButton();
    }

    static String interval(int seconds) {
        return seconds < 60 ? seconds + " s" : seconds % 60 == 0 ? seconds / 60 + " min" : seconds / 60 + " min " + seconds % 60 + " s";
    }

    /** The Autofill button doubles as the auto-update indicator: a countdown to the next update while it runs. */
    private void refreshAutofillButton() {
        if (autoUpdateOptions == null) {
            autofillButton.setText("Autofill");
            autofillButton.setForeground(null);
            autofillButton.setToolTipText("Estimates cells without data from the tuned ones");
            return;
        }
        long left = Math.max(0, autoUpdateSeconds() * 1000L - (System.currentTimeMillis() - lastAutoUpdateMs)) / 1000;
        autofillButton.setText(String.format(Locale.ROOT, "Autofill ⟳ %d:%02d", left / 60, left % 60));
        autofillButton.setForeground(new Color(0x2e7d32)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        String last = lastAutoUpdateCells < 0 ? "no update yet"
            : "last update " + new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date(lastAutoUpdateAt))
            + ", " + lastAutoUpdateCells + " cells";
        autofillButton.setToolTipText("<html>Auto-update every " + interval(autoUpdateSeconds()) + " is running<br>"
            + "Next in " + left + " s; " + last + "<br>Open Autofill to change the interval or stop it</html>");
    }

    String autofillButtonTextForTests() {
        return autofillButton.getText();
    }

    private void refreshLogButton() {
        logButton.setText(unreadWarnings == 0 ? "Log" : "Log (" + unreadWarnings + " ⚠)");
        logButton.setForeground(unreadWarnings == 0 ? null : new Color(0xe65100)); // [tag:fixed_color] status/data colour with the same meaning in every theme
    }

    private void burnToFlash() {
        if (session == null) {
            return;
        }
        if (simulator != null) {
            JOptionPane.showMessageDialog(this, "The simulator has no flash to burn.");
            return;
        }
        if (settings.finishingPassBeforeBurn) {
            int choice = JOptionPane.showConfirmDialog(this, "Run a light finishing pass (smooths cells that are not fully trusted) before burning?",
                "Burn to flash", JOptionPane.YES_NO_CANCEL_OPTION);
            if (choice == JOptionPane.CANCEL_OPTION || choice == JOptionPane.CLOSED_OPTION) {
                return;
            }
            if (choice == JOptionPane.YES_OPTION) {
                session.learner().finishingPass(now());
                maybeWrite(context.getCurrentConfigurationImage());
            }
        } else if (!confirm("Burn the tune (with the learned VE table) to the ECU's flash?")) {
            return;
        }
        pause();
        boolean started = context.burnTune(() -> {
            unburnedChanges = 0;
            logLine("Burned to flash");
            saveSession();
        });
        if (!started) {
            JOptionPane.showMessageDialog(this, "Burning is not possible right now (no ECU, or a tune review is open).");
        }
    }

    private boolean confirm(String text) {
        return JOptionPane.showConfirmDialog(this, text, "VE autotune", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION;
    }

    private JPopupMenu tableMenu() {
        JPopupMenu m = new JPopupMenu();
        JMenuItem reload = new JMenuItem("Reload from ECU");
        reload.addActionListener(e -> {
            BinaryProtocol bp = context.getBinaryProtocol();
            if (bp != null && bp.getControllerConfiguration() != null && session != null) {
                checkExternalChange(bp.getControllerConfiguration());
                logLine("Reloaded the VE table from the ECU");
            }
        });
        JMenuItem backup = new JMenuItem("Backup now");
        backup.addActionListener(e -> {
            if (session == null) {
                return;
            }
            try {
                File f = store.backup(ini == null ? "simulator" : ini.getSignature(), map == null ? "ve" : map.getTableName(), session);
                logLine("Backup written: " + f);
            } catch (java.io.IOException ex) {
                logLine("Backup failed: " + ex.getMessage());
            }
        });
        JMenuItem folder = new JMenuItem("Open backups folder");
        folder.addActionListener(e -> {
            try {
                java.nio.file.Files.createDirectories(store.backups().toPath());
                Desktop.getDesktop().open(store.backups());
            } catch (Exception ex) {
                logLine("Backups are in " + store.backups());
            }
        });
        JMenuItem test = new JMenuItem("Test write");
        test.setToolTipText("Writes the current table unchanged through Tuning to check that edits reach the ECU");
        test.addActionListener(e -> {
            if (session == null || veGrid == null) {
                return;
            }
            boolean ok = context.applyTuneEdit(img -> {
            });
            logLine(ok ? "Test write accepted by Tuning (check its write mode: Auto writes to RAM at once)" : "Test write refused: Tuning is not editable now");
        });
        JMenuItem info = new JMenuItem("Table info");
        info.addActionListener(e -> {
            if (session == null) {
                return;
            }
            VeLearner l = session.learner();
            JOptionPane.showMessageDialog(this, String.format(Locale.ROOT,
                "%s%nSize %d × %d, RPM %.0f–%.0f, load %.0f–%.0f%nStorage %s, step %s%nLambda %s, EGO %s, target %s",
                veGrid == null ? "Simulator table" : veGrid.title, l.cols, l.rows, l.rpmAxis[0], l.rpmAxis[l.cols - 1],
                l.loadAxis[0], l.loadAxis[l.rows - 1], veGrid == null ? "-" : veGrid.field.getType(),
                floatTable ? "any" : Double.toString(quantum), roles.get(Roles.Role.LAMBDA), roles.get(Roles.Role.EGO),
                map == null ? "-" : map.getLambdaTargetTableName()));
        });
        m.add(reload);
        m.add(backup);
        m.add(folder);
        m.add(test);
        m.addSeparator();
        m.add(info);
        return m;
    }

    JPopupMenu cellMenu(List<int[]> sel) {
        JPopupMenu m = new JPopupMenu();
        if (session == null || sel.isEmpty()) {
            return m;
        }
        VeLearner l = session.learner();
        boolean anyLocked = false;
        boolean anyUnlocked = false;
        for (int[] rc : sel) {
            if (l.isLocked(rc[0], rc[1])) {
                anyLocked = true;
            } else {
                anyUnlocked = true;
            }
        }
        String cells = sel.size() == 1 ? "cell" : sel.size() + " cells";
        JMenuItem lockItem = new JMenuItem("Lock " + cells);
        lockItem.setToolTipText("The autotuner never changes locked cells; you still can");
        lockItem.setEnabled(anyUnlocked);
        lockItem.addActionListener(e -> {
            l.setLocked(sel, true);
            repaintTables();
        });
        m.add(lockItem);
        JMenuItem unlockItem = new JMenuItem("Unlock " + cells);
        unlockItem.setEnabled(anyLocked);
        unlockItem.addActionListener(e -> {
            l.setLocked(sel, false);
            repaintTables();
        });
        m.add(unlockItem);
        m.addSeparator();
        add(m, "Set value…", () -> setValueDialog(sel));
        add(m, "Change by %…", () -> {
            String s = JOptionPane.showInputDialog(this, "Change by %", "2");
            Double p = parse(s);
            if (p != null) {
                l.setValues(now(), "Change by %", l.changeByPercent(sel, p));
            }
        });
        add(m, "Interpolate selection", () -> l.setValues(now(), "Interpolate", l.interpolateSelection(sel)));
        add(m, "Smooth…", () -> smoothDialog(sel));
        m.addSeparator();
        add(m, "Authority…", () -> {
            String s = JOptionPane.showInputDialog(this, "Authority for these cells, % of the normal limits (0 = never change)", "100");
            Double p = parse(s);
            if (p != null) {
                l.setAuthority(sel, p / 100);
            }
        });
        JMenu area = new JMenu("Allowed area");
        add(area, "Allow learning here", () -> l.setAllowed(sel, true));
        add(area, "Do not change these cells", () -> l.setAllowed(sel, false));
        m.add(area);
        m.addSeparator();
        add(m, "Revert to session start", () -> l.revertCells(now(), sel));
        add(m, "Reset statistics", () -> l.resetStatistics(sel));
        return m;
    }

    private static void add(JComponent menu, String text, Runnable r) {
        JMenuItem it = new JMenuItem(text);
        it.addActionListener(e -> r.run());
        menu.add(it);
    }

    private static Double parse(String s) {
        if (s == null) {
            return null;
        }
        try {
            return Double.parseDouble(s.trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void setValueDialog(List<int[]> sel) {
        if (session == null || sel.isEmpty()) {
            return;
        }
        VeLearner l = session.learner();
        String s = JOptionPane.showInputDialog(this, "VE value", String.format(Locale.ROOT, "%.2f", l.value(sel.get(0)[0], sel.get(0)[1])));
        Double v = parse(s);
        if (v != null) {
            Map<int[], Double> mm = new LinkedHashMap<>();
            for (int[] rc : sel) {
                mm.put(rc, v);
            }
            l.setValues(now(), "Set value", mm);
        }
    }

    private void smoothDialog(List<int[]> sel) {
        if (session == null) {
            return;
        }
        if (sel.isEmpty()) {
            selectAll();
            sel = selection();
        }
        List<int[]> cells = sel;
        JSlider amount = new JSlider(0, 100, 40);
        amount.setMajorTickSpacing(25);
        amount.setPaintTicks(true);
        amount.addChangeListener(e -> setPreview(session.learner().smooth(cells, amount.getValue() / 100.0), null));
        setPreview(session.learner().smooth(cells, 0.4), null);
        int choice = JOptionPane.showConfirmDialog(this, new Object[]{"Smoothing amount (preview on the grid)", amount},
            "Smooth selection", JOptionPane.OK_CANCEL_OPTION);
        setPreview(null, null);
        if (choice == JOptionPane.OK_OPTION) {
            session.learner().setValues(now(), "Smooth", session.learner().smooth(cells, amount.getValue() / 100.0));
        }
    }

    void logLine(String text) {
        String stamp = new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date());
        log.append(stamp + "  " + text + "\n");
        log.setCaretPosition(log.getDocument().getLength());
    }

    // ------------------------------------------------------------------ side panel

    private JComponent coverageContent;

    private final class SidePanel extends JPanel {
        final CoverageBar bar = new CoverageBar();
        final JLabel coverage = new JLabel();
        final JPanel risks = new JPanel(new GridLayout(0, 1));
        final JPanel legend = new JPanel(new GridLayout(0, 2, 8, 0));
        final JPanel hints = new JPanel(new GridLayout(0, 1));
        private JPanel hintsBox;
        private String lastKey = "";
        /** All risks listed, or the two main ones and "+N more" */
        private boolean risksExpanded;

        SidePanel() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            JPanel cond = box("What stops learning");
            cond.add(lights);
            add(cond);
            // coverage and the cell counts in one area, with a show / hide button for its title
            JPanel cov = box("");
            JPanel content = new JPanel() {
                @Override
                public Component add(Component c) {
                    if (c instanceof JComponent) {
                        ((JComponent) c).setAlignmentX(LEFT_ALIGNMENT);
                    }
                    return super.add(c);
                }
            };
            content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
            content.setAlignmentX(LEFT_ALIGNMENT);
            content.setBorder(BorderFactory.createEmptyBorder(2, 6, 4, 6));
            content.add(bar);
            content.add(coverage);
            content.add(risks);
            content.add(Box.createVerticalStrut(6));
            content.add(legend);
            coverageContent = content;
            coverageToggle = collapser("Tuning coverage", content, "showCoverage");
            cov.add(coverageToggle);
            cov.add(content);
            add(cov);
            hintsBox = box("Hints");
            hintsBox.add(hints);
            add(hintsBox);
            hintsBox.setVisible(false);
        }

        private JPanel box(String title) {
            JPanel p = new JPanel() {
                @Override
                public Component add(Component c) {
                    if (c instanceof JComponent) {
                        ((JComponent) c).setAlignmentX(LEFT_ALIGNMENT);
                    }
                    return super.add(c);
                }

                @Override
                public Dimension getMaximumSize() {
                    return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
                }
            };
            p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
            p.setBorder(BorderFactory.createTitledBorder(title));
            p.setAlignmentX(LEFT_ALIGNMENT);
            return p;
        }

        void refresh() {
            if (session == null) {
                coverage.setText("No session");
                return;
            }
            Coverage cov = new Coverage(session);
            bar.counts = cov.counts;
            bar.repaint();
            Double acc = lastAutofillAccuracy;
            coverage.setText(String.format(Locale.ROOT, "%.0f %% of cells tuned · %.0f %% of driving time%s",
                cov.tunedCellShare * 100, cov.tunedTimeShare * 100,
                acc == null ? "" : String.format(Locale.ROOT, " · autofill ± %.1f %%", acc)));
            coverage.setToolTipText("Share of cells tuned, and of the time you drove in tuned cells");
            String key = cov.risks.size() + "|" + cov.counts + "|" + session.hints().hints() + "|" + selection().size()
                + "|" + risksExpanded;
            if (!key.equals(lastKey)) {
                lastKey = key;
                risks.removeAll();
                // the two most important risks; a click on "+N more" lists the rest, "Show less" folds them again
                Font small = getFont().deriveFont(getFont().getSize2D() - 1f);
                for (int i = 0; i < cov.risks.size(); i++) {
                    Coverage.Risk r = cov.risks.get(i);
                    if (i < 2 || risksExpanded) {
                        JLabel l = new JLabel("<html>● " + r.text + "</html>");
                        l.setFont(small);
                        l.setToolTipText(r.text);
                        l.setForeground(r.level == Coverage.Level.RED ? new Color(0xc62828) : r.level == Coverage.Level.AMBER ? new Color(0xef6c00) : AutotunePalette.muted()); // [tag:fixed_color] status/data colour with the same meaning in every theme
                        risks.add(l);
                    }
                }
                if (cov.risks.size() > 2) {
                    JButton more = new JButton(risksExpanded ? "▴ Show less" : "▸ +" + (cov.risks.size() - 2) + " more");
                    more.setFont(small);
                    more.setBorderPainted(false);
                    more.setContentAreaFilled(false);
                    more.setFocusPainted(false);
                    more.setMargin(new Insets(0, 0, 0, 0));
                    more.setHorizontalAlignment(SwingConstants.LEADING);
                    more.setForeground(CalibrationColorPalette.selection());
                    more.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    more.setToolTipText(risksExpanded ? "List only the two main risks" : "List every risk");
                    more.addActionListener(e -> {
                        risksExpanded = !risksExpanded;
                        refresh();
                    });
                    risks.add(more);
                }
                legend.removeAll();
                for (Map.Entry<VeLearner.Status, Integer> e : cov.counts.entrySet()) {
                    if (e.getValue() == 0) {
                        // only the groups that have cells
                        continue;
                    }
                    JLabel l = new JLabel(e.getKey().label + "  " + e.getValue());
                    l.setIcon(VeAutotuneCellMarks.legendIcon(e.getKey()));
                    // the pointer on a count frames that group's cells in the table
                    VeLearner.Status status = e.getKey();
                    l.setToolTipText("Point here to frame the " + status.label.toLowerCase(Locale.ROOT) + " cells");
                    l.addMouseListener(new java.awt.event.MouseAdapter() {
                        @Override
                        public void mouseEntered(java.awt.event.MouseEvent ev) {
                            highlightGroup(status);
                        }

                        @Override
                        public void mouseExited(java.awt.event.MouseEvent ev) {
                            highlightGroup(null);
                        }
                    });
                    legend.add(l);
                }
                hints.removeAll();
                List<String> hs = session.hints().hints();
                hintsBox.setVisible(!hs.isEmpty());
                for (String s : hs) {
                    JLabel l = new JLabel("<html><div style='width:240px'>" + s + "</div></html>");
                    l.setForeground(new Color(0x1565c0)); // [tag:fixed_color] status/data colour with the same meaning in every theme
                    hints.add(l);
                }
                revalidate();
                // groups come and go: repaint, or a removed count stays on screen
                repaint();
            }
        }

    }

    private Double lastAutofillAccuracy;

    private void openAutofill() {
        if (session == null) {
            return;
        }
        ConfigurationImage image = context.getCurrentConfigurationImage();
        java.util.function.Function<String, Double> tuneValue = name -> {
            if (ini == null || image == null || !ini.findIniField(name).isPresent()) {
                return null;
            }
            try {
                return ExpressionEvaluator.evaluateNumericExpression(name, ini, image);
            } catch (RuntimeException e) {
                return null;
            }
        };
        AutofillDialog.open(SwingUtilities.getWindowAncestor(this), session, selection(), tuneValue, new AutofillDialog.Host() {
            public void preview(Autofill.Result r) {
                setPreview(r.values, r.plusMinus);
            }

            public void accept(Autofill.Result r) {
                Autofill.accept(session.learner(), r, now());
                setPreview(null, null);
                lastAutofillAccuracy = Double.isFinite(r.insideError) ? r.insideError : null;
                logLine("Autofill filled " + r.values.size() + " cells (undoable)");
            }

            public void clearPreview() {
                setPreview(null, null);
            }

            public void setAutoUpdate(Autofill.Options o, boolean on, int seconds) {
                setAutofillAutoUpdate(o, on, seconds);
            }

            public boolean isAutoUpdating() {
                return autoUpdateOptions != null;
            }

            public int autoUpdateSeconds() {
                return VeAutotunePane.this.autoUpdateSeconds();
            }
        });
    }

    private static final class CoverageBar extends JComponent {
        Map<VeLearner.Status, Integer> counts = Collections.emptyMap();

        CoverageBar() {
            setPreferredSize(new Dimension(250, 16));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, 16));
            setAlignmentX(LEFT_ALIGNMENT);
        }

        @Override
        protected void paintComponent(Graphics g) {
            int total = 0;
            for (int v : counts.values()) {
                total += v;
            }
            if (total == 0) {
                return;
            }
            int x = 0, w = getWidth();
            for (Map.Entry<VeLearner.Status, Integer> e : counts.entrySet()) {
                int ww = (int) Math.round(e.getValue() / (double) total * w);
                g.setColor(VeGridView.statusColour(e.getKey()));
                g.fillRect(x, 0, ww, getHeight());
                x += ww;
            }
        }
    }

}
