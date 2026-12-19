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
    private final JComboBox<VeGridView.Show> showBox = new JComboBox<>(VeGridView.Show.values());
    private final JComboBox<VeGridView.Colours> coloursBox = new JComboBox<>(VeGridView.Colours.values());
    private final JComboBox<String> tableBox = new JComboBox<>();
    private final JButton tableMenu = new JButton("Table ▾");
    private final JButton revert = new JButton("Revert VE");
    private final JButton burn = new JButton("Burn to flash…");
    private final JToggleButton demo = new JToggleButton("Simulator");
    // mode bar
    private final JComboBox<AutotuneSettings.Preset> presetBox = new JComboBox<>(AutotuneSettings.Preset.values());
    private final JComboBox<String> modeBox = new JComboBox<>(new String[]{"VE", "Lambda delay", "Both"});
    private final JLabel delayStatus = new JLabel();
    private final JButton undo = new JButton("Undo last");
    private final JButton undoMinute = new JButton("Undo last minute");
    private final JButton smoothSel = new JButton("Smooth selection…");

    final VeGridView grid = new VeGridView();
    private final LambdaChart chart = new LambdaChart();
    private final LambdaChart.Lights lights = new LambdaChart.Lights();
    private final GaugeRow gauges = new GaugeRow();
    private final SidePanel side = new SidePanel();
    private final JTextArea log = new JTextArea();
    private final JTabbedPane tabs = new JTabbedPane();
    private final SettingsTabsAccess settingsTabs;

    private final javax.swing.Timer timer = new javax.swing.Timer(TICK_MS, e -> tick());

    // connection and tune
    private BinaryProtocol protocol;
    private IniFileModel ini;
    private List<VeAnalyzeMap> maps = new ArrayList<>();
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
    private final List<IniFilter> iniFilters = new ArrayList<>();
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
    private DelayTester.Built delayBuilt;
    private final long startNanos = System.nanoTime();

    public VeAutotunePane(UIContext context) {
        super(new BorderLayout());
        this.context = context;
        settingsTabs = new SettingsTabsAccess(this::applySettings, this::applyRoles);

        JPanel live = buildLiveTab();
        tabs.addTab("Live & Autotune", live);
        tabs.addTab("Mapping", settingsTabs.mapping());
        tabs.addTab("Filters", settingsTabs.filters());
        tabs.addTab("Tuning settings", settingsTabs.tuning());
        log.setEditable(false);
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        tabs.addTab("Log", new JScrollPane(log));
        add(tabs);
        settingsTabs.load(settings, new Roles(), Collections.emptySet());

        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
                if (isShowing()) {
                    tick();
                    timer.start();
                } else {
                    timer.stop();
                    pause();
                    unsubscribe();
                    saveSession();
                }
            }
        });
    }

    // ------------------------------------------------------------------ layout

    private JPanel buildLiveTab() {
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 2));
        top.add(start);
        status.setFont(status.getFont().deriveFont(Font.BOLD));
        top.add(status);
        top.add(new JLabel("  Show:"));
        top.add(showBox);
        top.add(coloursBox);
        top.add(tableBox);
        tableBox.setVisible(false);
        top.add(tableMenu);
        top.add(revert);
        top.add(burn);
        top.add(demo);
        demo.setToolTipText("Run a demo session on the built-in simulated engine (no ECU needed)");

        JPanel mode = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 2));
        mode.add(new JLabel("Preset"));
        mode.add(presetBox);
        mode.add(new JLabel("  Tune:"));
        mode.add(modeBox);
        mode.add(delayStatus);
        mode.add(undo);
        mode.add(undoMinute);
        mode.add(smoothSel);

        JPanel bars = new JPanel(new GridLayout(2, 1));
        bars.add(top);
        bars.add(mode);

        JPanel chartRow = new JPanel(new BorderLayout(6, 0));
        chartRow.add(chart);
        chartRow.add(lights, BorderLayout.EAST);
        chartRow.setPreferredSize(new Dimension(600, 130));

        JPanel upper = new JPanel(new BorderLayout(0, 6));
        upper.add(gauges, BorderLayout.NORTH);
        upper.add(chartRow, BorderLayout.CENTER);

        JPanel centre = new JPanel(new BorderLayout(0, 6));
        centre.add(upper, BorderLayout.NORTH);
        centre.add(grid, BorderLayout.CENTER);

        JScrollPane sideScroll = new JScrollPane(side, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        sideScroll.setPreferredSize(new Dimension(290, 400));
        sideScroll.setBorder(BorderFactory.createEmptyBorder());

        JPanel live = new JPanel(new BorderLayout(8, 6));
        live.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        live.add(bars, BorderLayout.NORTH);
        live.add(centre);
        live.add(sideScroll, BorderLayout.EAST);

        start.addItemListener(e -> {
            if (session != null) {
                session.setRunning(start.isSelected());
                if (!start.isSelected()) {
                    afterPause();
                }
            }
            start.setText(start.isSelected() ? "Pause" : "Start tuning");
        });
        showBox.addActionListener(e -> {
            grid.setShow((VeGridView.Show) showBox.getSelectedItem());
            side.refreshDelayButtons();
        });
        coloursBox.addActionListener(e -> grid.setColours((VeGridView.Colours) coloursBox.getSelectedItem()));
        coloursBox.setSelectedItem(VeGridView.Colours.TUNING);
        tableBox.addActionListener(e -> {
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
        });
        presetBox.addActionListener(e -> {
            if (configuring) {
                return;
            }
            AutotuneSettings s = settings.copy();
            s.applyPreset((AutotuneSettings.Preset) presetBox.getSelectedItem());
            applySettings(s);
        });
        modeBox.addActionListener(e -> {
            if (configuring) {
                return;
            }
            AutotuneSettings s = settings.copy();
            s.tuneMode = AutotuneSettings.TuneMode.values()[modeBox.getSelectedIndex()];
            applySettings(s);
        });
        undo.addActionListener(e -> {
            if (session != null && session.learner().undoLast()) {
                logLine("Undid the last change");
            }
        });
        undoMinute.addActionListener(e -> {
            if (session != null) {
                int n = session.learner().undoSince(now(), 60);
                logLine("Undid " + n + " changes from the last minute");
            }
        });
        smoothSel.addActionListener(e -> smoothDialog(grid.selection()));

        grid.setActions(new VeGridView.Actions() {
            @Override
            public void doubleClicked(int r, int c) {
                List<int[]> one = Collections.singletonList(new int[]{r, c});
                if (grid.shown() == VeGridView.Show.DELAY) {
                    editDelay(one);
                } else if (grid.shown() == VeGridView.Show.VE) {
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
        gauges.setChannelsChanged(this::unsubscribe);
        return live;
    }

    // ------------------------------------------------------------------ tick: connection, samples, writes

    private double now() {
        return (System.nanoTime() - startNanos) / 1e9;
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
        }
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
        periodic();
        repaintThrottled();
    }

    private void process(Map<String, Double> frame) {
        lastFrame = frame;
        Sample s = new Sample(now(), frame, roles);
        session.process(s);
        gauges.update(frame);
        settingsTabs.live(frame);
        for (IniFilter f : iniFilters) {
            f.show(frame);
        }
    }

    private void periodic() {
        long t = System.currentTimeMillis();
        if (t - lastSaveMs > SAVE_MS) {
            lastSaveMs = t;
            saveSession();
        }
        if (autoUpdateOptions != null && t - lastAutoUpdateMs > 120_000) {
            lastAutoUpdateMs = t;
            Autofill.Result res = new Autofill(session.learner(), session.settings()).run(autoUpdateOptions);
            if (!res.values.isEmpty()) {
                Autofill.accept(session.learner(), res, now());
                logLine("Autofill updated " + res.values.size() + " cells");
            }
        }
        while (warningsShown < session.warnings().size()) {
            logLine("⚠ " + session.warnings().get(warningsShown++));
        }
    }

    private void repaintThrottled() {
        long t = System.currentTimeMillis();
        if (t - lastPaintMs < 100) {
            return;
        }
        lastPaintMs = t;
        updateStatus();
        grid.repaint();
        chart.repaint();
        lights.update(session == null ? Collections.emptySet() : session.filter().activeConditions());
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
        } else if (session.lastReason() == null) {
            status.setText("● LEARNING");
            status.setForeground(new Color(0x2e7d32)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        } else {
            status.setText("Not learning: " + session.lastReason().label);
            status.setForeground(session.lastReason().colour.darker());
        }
        if (session.learner().isLeanAlarm()) {
            status.setText(status.getText() + " · LEAN ALARM");
            status.setForeground(new Color(0xc62828)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        }
        delayStatus.setText(settings.tuneMode == AutotuneSettings.TuneMode.VE || tester == null ? ""
            : "  Delay test: " + tester.status() + " (" + tester.measuredCount() + " measured, " + tester.rejectedCount() + " rejected)");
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

    // ------------------------------------------------------------------ configure

    private void configure(ConfigurationImage image) {
        configuring = true;
        try {
            session = null;
            maps = new ArrayList<>();
            tableBox.removeAllItems();
            if (ini == null || image == null) {
                status.setText("Waiting for a tune");
                grid.setSession(null, null);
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
                grid.setSession(null, null);
                return;
            }
            for (VeAnalyzeMap m : maps) {
                tableBox.addItem(m.getTableName());
            }
            tableBox.setVisible(maps.size() > 1);
        } finally {
            configuring = false;
        }
        openMap(maps.get(0));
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
            String txc = target.xChannel, tyc = target.yChannel;
            AutotuneSession.TargetLookup lookup = s -> {
                double x = s.named(txc), y = s.named(tyc);
                return Double.isFinite(x) && Double.isFinite(y) ? r.isLambdaAfr()
                    ? com.rusefi.ui.widgets.tune.autotune.Grids.interpolate(tx, ty, tv, x, y) / 14.7
                    : com.rusefi.ui.widgets.tune.autotune.Grids.interpolate(tx, ty, tv, x, y) : Double.NaN;
            };
            roles = r;
            session = new AutotuneSession(r, settings, learner, lookup);
            session.setDelayTester(new DelayTester(rpmAxis, loadAxis, settings.delayTestCellCount));
            setupIniFilters();
            offerSavedSession(saved, values);
            double[][] targetShown = new double[loadAxis.length][rpmAxis.length];
            for (int i = 0; i < loadAxis.length; i++) {
                for (int j = 0; j < rpmAxis.length; j++) {
                    targetShown[i][j] = com.rusefi.ui.widgets.tune.autotune.Grids.interpolate(tx, ty, tv, rpmAxis[j], loadAxis[i])
                        / (r.isLambdaAfr() ? 14.7 : 1);
                }
            }
            grid.setSession(session, targetShown);
            chart.setSession(session);
            gauges.configure(ini, r, session);
            settingsTabs.load(settings, r, channels);
            configuring = true;
            presetBox.setSelectedItem(settings.preset);
            modeBox.setSelectedIndex(settings.tuneMode.ordinal());
            configuring = false;
            writtenVersion = learner.version();
            unburnedChanges = 0;
            String missing = r.missingRequired();
            status.setText(missing.isEmpty() ? "Ready" : "Map these signals first: " + missing);
            logLine("Opened " + ve.title + " (" + rpmAxis.length + "×" + loadAxis.length + "), lambda " + m.getLambdaChannel()
                + ", target " + m.getLambdaTargetTableName());
        } catch (RuntimeException ex) {
            session = null;
            grid.setSession(null, null);
            status.setText("VE autotune unavailable — " + ex.getMessage());
        }
        unsubscribe();
    }

    private void offerSavedSession(SessionStore.Saved saved, double[][] ecuValues) {
        if (saved == null || saved.state == null || saved.rpmAxis == null || !Arrays.equals(saved.rpmAxis, session.learner().rpmAxis)
            || !Arrays.equals(saved.loadAxis, session.learner().loadAxis)) {
            return;
        }
        boolean same = true;
        for (int r = 0; r < ecuValues.length && same; r++) {
            for (int c = 0; c < ecuValues[0].length; c++) {
                if (Math.abs(ecuValues[r][c] - saved.learned[r][c]) > tolerance()) {
                    same = false;
                    break;
                }
            }
        }
        String when = new SimpleDateFormat("d MMM HH:mm", Locale.ROOT).format(new Date(saved.savedAt));
        Object[] options = same
            ? new Object[]{"Continue session", "Start new"}
            : new Object[]{"Continue session", "Restore learned table", "Start new"};
        int choice = JOptionPane.showOptionDialog(this, same
                ? "Continue the autotune session from " + when + "? Statistics, locks and the delay table are kept."
                : "The ECU's VE table differs from the session saved " + when + ".\n"
                + "Continue with the ECU's values, or restore the learned table into ECU RAM?",
            "VE autotune session", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        if (choice < 0 || options[choice].equals("Start new")) {
            return;
        }
        session.learner().importState(saved.state);
        if (saved.delayTable != null) {
            session.delay().acceptTable(saved.delayTable, saved.delayLag);
        }
        if ("Restore learned table".equals(options[choice])) {
            Map<int[], Double> m = new LinkedHashMap<>();
            for (int r = 0; r < saved.learned.length; r++) {
                for (int c = 0; c < saved.learned[0].length; c++) {
                    m.put(new int[]{r, c}, saved.learned[r][c]);
                }
            }
            session.learner().setValues(now(), "Restore session", m);
            logLine("Restored the learned table from the session of " + when);
        } else {
            logLine("Continued the session of " + when);
        }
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

    private void setupIniFilters() {
        JPanel panel = settingsTabs.iniPanel();
        panel.removeAll();
        iniFilters.clear();
        Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (VeAnalyzeFilter f : ini.getVeAnalyzeFilters()) {
            if (!f.isStandard() && seen.add(f.getName())) {
                iniFilters.add(new IniFilter(f, panel));
            }
        }
        session.addExtraFilter(s -> {
            for (IniFilter f : iniFilters) {
                if (!f.passes(s.raw())) {
                    return ExclusionFilter.Reason.INI_FILTER;
                }
            }
            return null;
        });
        panel.revalidate();
    }

    private final class IniFilter {
        final VeAnalyzeFilter rule;
        final JLabel state = new JLabel();
        final JSpinner limit;

        IniFilter(VeAnalyzeFilter rule, JPanel panel) {
            this.rule = rule;
            limit = SettingsTabsAccess.iniFilterRow(panel, rule, state);
        }

        boolean passes(Map<String, Double> frame) {
            Double v = frame.get(rule.getOutputChannel());
            // channels the ECU does not report do not block
            return v == null || !Double.isFinite(v) || VeAutotune.passes(rule, v, ((Number) limit.getValue()).doubleValue());
        }

        void show(Map<String, Double> frame) {
            Double v = frame.get(rule.getOutputChannel());
            state.setText(v == null || !Double.isFinite(v) ? "No data"
                : String.format(Locale.ROOT, "%.2f  %s", v, passes(frame) ? "Pass" : "Blocked"));
        }
    }

    // ------------------------------------------------------------------ subscription

    private Set<String> wantedChannels() {
        Set<String> names = new LinkedHashSet<>(roles.all().values());
        if (targetGrid != null) {
            names.add(targetGrid.xChannel);
            names.add(targetGrid.yChannel);
        }
        names.addAll(gauges.channels());
        for (IniFilter f : iniFilters) {
            names.add(f.rule.getOutputChannel());
        }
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

    private void startDemo() {
        if (session == null) {
            // no tune: a generic 16×16 table with a flat VE of 60
            double[] rpm = new double[16], load = new double[16];
            for (int i = 0; i < 16; i++) {
                rpm[i] = 800 + i * 400;
                load[i] = 20 + i * 6;
            }
            AutotuneSettings s = AutotuneSettings.of(AutotuneSettings.Preset.ROUGH_IN);
            settings = s;
            VeLearner l = new VeLearner(rpm, load, com.rusefi.ui.widgets.tune.autotune.Grids.filled(16, 16, 60), 0, 200, s);
            roles = Roles.auto(EngineSimulator.RPM, EngineSimulator.MAP, EngineSimulator.LAMBDA, null,
                Arrays.asList(EngineSimulator.TPS, EngineSimulator.CLT, EngineSimulator.VSS, EngineSimulator.DFCO,
                    EngineSimulator.PW, EngineSimulator.VBATT, EngineSimulator.IAT));
            session = new AutotuneSession(roles, s, l, x -> 1.0);
            session.setDelayTester(new DelayTester(rpm, load, s.delayTestCellCount));
            grid.setSession(session, com.rusefi.ui.widgets.tune.autotune.Grids.filled(16, 16, 1.0));
            chart.setSession(session);
            gauges.configure(null, roles, session);
            settingsTabs.load(s, roles, new HashSet<>(roles.all().values()));
            veGrid = null;
            configuring = true;
            presetBox.setSelectedItem(s.preset);
            modeBox.setSelectedIndex(s.tuneMode.ordinal());
            configuring = false;
        }
        VeLearner l = session.learner();
        simulator = new EngineSimulator(l.rpmAxis, l.loadAxis, EngineSimulator.naShape(l.rpmAxis, l.loadAxis), 7);
        Roles simRoles = Roles.auto(EngineSimulator.RPM, EngineSimulator.MAP, EngineSimulator.LAMBDA, null,
            Arrays.asList(EngineSimulator.TPS, EngineSimulator.CLT, EngineSimulator.VSS, EngineSimulator.DFCO,
                EngineSimulator.PW, EngineSimulator.VBATT, EngineSimulator.IAT));
        roles.all().clear();
        roles.all().putAll(simRoles.all());
        roles.setLambdaAfr(false, 14.7);
        unsubscribe();
        start.setEnabled(true);
        logLine("Simulator demo: hidden true VE peaks near 4500 rpm; delay 0.04 + 9000/(rpm×MAP) s, lag 60 ms. Nothing is written to the ECU.");
    }

    private void stopDemo() {
        simulator = null;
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
        gauges.update(lastFrame);
        settingsTabs.live(lastFrame);
        periodic();
        repaintThrottled();
    }

    // ------------------------------------------------------------------ actions

    private void pause() {
        if (start.isSelected()) {
            start.setSelected(false);
        }
    }

    private void afterPause() {
        saveSession();
        if (session != null && session.delayTester() != null) {
            session.delayTester().abort();
        }
    }

    private void applySettings(AutotuneSettings s) {
        settings = s.copy();
        if (session != null) {
            session.setSettings(settings);
        }
        configuring = true;
        presetBox.setSelectedItem(settings.preset);
        modeBox.setSelectedIndex(settings.tuneMode.ordinal());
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

    private JPopupMenu cellMenu(List<int[]> sel) {
        JPopupMenu m = new JPopupMenu();
        if (session == null || sel.isEmpty()) {
            return m;
        }
        VeLearner l = session.learner();
        if (grid.shown() == VeGridView.Show.DELAY) {
            add(m, "Edit lambda delay…", () -> editDelay(sel));
            add(m, "Delay test cell on/off", () -> sel.forEach(rc -> session.delayTester().toggle(rc[0], rc[1])));
            return m;
        }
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
        add(m, "Lock", () -> l.setLocked(sel, true));
        add(m, "Unlock", () -> l.setLocked(sel, false));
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
        add(m, "Delay test cell on/off", () -> sel.forEach(rc -> session.delayTester().toggle(rc[0], rc[1])));
        add(m, "Edit lambda delay…", () -> {
            showBox.setSelectedItem(VeGridView.Show.DELAY);
            editDelay(sel);
        });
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
            grid.selectAll();
            sel = grid.selection();
        }
        List<int[]> cells = sel;
        JSlider amount = new JSlider(0, 100, 40);
        amount.setMajorTickSpacing(25);
        amount.setPaintTicks(true);
        amount.addChangeListener(e -> grid.setPreview(session.learner().smooth(cells, amount.getValue() / 100.0), null));
        grid.setPreview(session.learner().smooth(cells, 0.4), null);
        int choice = JOptionPane.showConfirmDialog(this, new Object[]{"Smoothing amount (preview on the grid)", amount},
            "Smooth selection", JOptionPane.OK_CANCEL_OPTION);
        grid.setPreview(null, null);
        if (choice == JOptionPane.OK_OPTION) {
            session.learner().setValues(now(), "Smooth", session.learner().smooth(cells, amount.getValue() / 100.0));
        }
    }

    private void editDelay(List<int[]> sel) {
        if (session == null) {
            return;
        }
        if (delayBuilt == null) {
            delayBuilt = session.delayTester().build(settings);
            grid.setDelayPreview(delayBuilt.deadTime, delayBuilt.measured);
        }
        int[] f = sel.get(0);
        String s = JOptionPane.showInputDialog(this, "Dead time (ms)", String.format(Locale.ROOT, "%.0f", delayBuilt.deadTime[f[0]][f[1]] * 1000));
        Double v = parse(s);
        if (v != null) {
            for (int[] rc : sel) {
                delayBuilt.deadTime[rc[0]][rc[1]] = v / 1000;
                delayBuilt.measured[rc[0]][rc[1]] = true;
            }
            grid.repaint();
        }
    }

    void logLine(String text) {
        String stamp = new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date());
        log.append(stamp + "  " + text + "\n");
        log.setCaretPosition(log.getDocument().getLength());
    }

    // ------------------------------------------------------------------ side panel

    private final class SidePanel extends JPanel {
        final CoverageBar bar = new CoverageBar();
        final JLabel coverage = new JLabel();
        final JPanel risks = new JPanel(new GridLayout(0, 1));
        final JButton autofill = new JButton("Autofill…");
        final JPanel legend = new JPanel(new GridLayout(0, 1));
        final JPanel hints = new JPanel(new GridLayout(0, 1));
        final JLabel stats = new JLabel();
        final JLabel selection = new JLabel();
        final JPanel delayButtons = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 2));
        final JButton lock = new JButton("Lock");
        final JButton unlock = new JButton("Unlock");
        final JButton lockTuned = new JButton("Lock tuned");
        private String lastKey = "";

        SidePanel() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            JPanel cov = box("Tuning coverage");
            cov.add(bar);
            cov.add(coverage);
            cov.add(risks);
            JPanel af = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 2));
            af.add(autofill);
            cov.add(af);
            add(cov);
            JPanel leg = box("Cells");
            leg.add(legend);
            add(leg);
            JPanel h = box("Hints");
            h.add(hints);
            add(h);
            JPanel d = box("Lambda delay");
            String[] names = {"Build", "Smooth", "Accept", "Reset", "Clear"};
            for (String n : names) {
                JButton b = new JButton(n);
                b.addActionListener(e -> delayAction(n));
                delayButtons.add(b);
            }
            d.add(delayButtons);
            add(d);
            JPanel st = box("Stats");
            st.add(stats);
            add(st);
            JPanel sel = box("Selection");
            sel.add(selection);
            JPanel lockRow = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 2));
            lockRow.add(lock);
            lockRow.add(unlock);
            lockRow.add(lockTuned);
            sel.add(lockRow);
            add(sel);
            autofill.addActionListener(e -> openAutofill());
            lock.addActionListener(e -> {
                if (session != null) {
                    session.learner().setLocked(grid.selection(), true);
                }
            });
            unlock.addActionListener(e -> {
                if (session != null) {
                    session.learner().setLocked(grid.selection(), false);
                }
            });
            lockTuned.addActionListener(e -> {
                if (session != null) {
                    logLine("Locked " + session.learner().lockTuned() + " tuned cells");
                }
            });
            refreshDelayButtons();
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

        void refreshDelayButtons() {
            for (Component c : delayButtons.getComponents()) {
                c.setEnabled(grid.shown() == VeGridView.Show.DELAY);
            }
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
            coverage.setText(String.format(Locale.ROOT, "<html><div style='width:230px'>%.0f %% of cells tuned<br>%.0f %% of driving time in tuned cells%s</div></html>",
                cov.tunedCellShare * 100, cov.tunedTimeShare * 100,
                acc == null ? "" : String.format(Locale.ROOT, "<br>Autofill accuracy ± %.1f %%", acc)));
            String key = cov.risks.size() + "|" + cov.counts + "|" + session.hints().hints() + "|" + grid.selection().size();
            if (!key.equals(lastKey)) {
                lastKey = key;
                risks.removeAll();
                for (Coverage.Risk r : cov.risks) {
                    JLabel l = new JLabel("<html><div style='width:230px'>● " + r.text + "</div></html>");
                    l.setForeground(r.level == Coverage.Level.RED ? new Color(0xc62828) : r.level == Coverage.Level.AMBER ? new Color(0xef6c00) : AutotunePalette.muted()); // [tag:fixed_color] status/data colour with the same meaning in every theme
                    risks.add(l);
                }
                legend.removeAll();
                for (Map.Entry<VeLearner.Status, Integer> e : cov.counts.entrySet()) {
                    JLabel l = new JLabel(e.getKey().label + "  " + e.getValue());
                    l.setIcon(new ColourIcon(VeGridView.statusColour(e.getKey())));
                    legend.add(l);
                }
                hints.removeAll();
                List<String> hs = session.hints().hints();
                if (hs.isEmpty()) {
                    JLabel none = new JLabel("No patterns found yet");
                    none.setForeground(AutotunePalette.muted());
                    hints.add(none);
                }
                for (String s : hs) {
                    JLabel l = new JLabel("<html><div style='width:240px'>" + s + "</div></html>");
                    l.setForeground(new Color(0x1565c0)); // [tag:fixed_color] status/data colour with the same meaning in every theme
                    hints.add(l);
                }
                revalidate();
            }
            DelayTester t = session.delayTester();
            stats.setText(String.format(Locale.ROOT, "<html><div style='width:230px'>Learning time %.0f s<br>Changes %d · unburned %d<br>Delay: %s%s",
                session.learningSeconds(), session.learner().history().size(), unburnedChanges,
                session.delay().usesTable() ? "measured table" : String.format(Locale.ROOT, "%.0f ms + %.0f/(rpm×load) s, lag %.0f ms",
                    settings.delayA * 1000, settings.delayB, settings.delayLag * 1000),
                t == null ? "" : String.format(Locale.ROOT, "<br>Delay tests %d, rejected %d", t.measuredCount(), t.rejectedCount())) + "</div></html>");
            List<int[]> sel = grid.selection();
            if (sel.isEmpty()) {
                selection.setText("Click or drag on the grid");
            } else {
                double s = 0;
                for (int[] rc : sel) {
                    s += session.learner().value(rc[0], rc[1]);
                }
                selection.setText(String.format(Locale.ROOT, "%d cells, mean VE %.1f", sel.size(), s / sel.size()));
            }
        }

        private void delayAction(String name) {
            if (session == null) {
                return;
            }
            switch (name) {
                case "Build":
                    delayBuilt = session.delayTester().build(settings);
                    grid.setDelayPreview(delayBuilt.deadTime, delayBuilt.measured);
                    logLine(String.format(Locale.ROOT, "Delay table built: fit %.0f ms + %.0f/(rpm×load), lag %.0f ms",
                        delayBuilt.a * 1000, delayBuilt.b, delayBuilt.lag * 1000));
                    break;
                case "Smooth":
                    if (delayBuilt != null) {
                        DelayTester.smooth(delayBuilt);
                        grid.repaint();
                    }
                    break;
                case "Accept":
                    if (delayBuilt != null) {
                        session.delay().acceptTable(delayBuilt.deadTime, delayBuilt.lag);
                        AutotuneSettings s = settings.copy();
                        s.useMeasuredDelayTable = true;
                        s.delayLag = delayBuilt.lag;
                        settings = s;
                        session.setSettings(s);
                        grid.setDelayPreview(null, null);
                        logLine("The learner now uses the measured delay table");
                        saveSession();
                    }
                    break;
                case "Reset":
                    session.delay().resetToGeneric(settings);
                    delayBuilt = null;
                    grid.setDelayPreview(null, null);
                    logLine("Lambda delay reset to the generic formula");
                    break;
                default:
                    if (confirm("Clear all lambda delay test results?")) {
                        session.delayTester().clearResults();
                        delayBuilt = null;
                        grid.setDelayPreview(null, null);
                    }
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
        AutofillDialog.open(SwingUtilities.getWindowAncestor(this), session, grid.selection(), tuneValue, new AutofillDialog.Host() {
            public void preview(Autofill.Result r) {
                grid.setPreview(r.values, r.plusMinus);
            }

            public void accept(Autofill.Result r) {
                Autofill.accept(session.learner(), r, now());
                grid.setPreview(null, null);
                lastAutofillAccuracy = Double.isFinite(r.insideError) ? r.insideError : null;
                logLine("Autofill filled " + r.values.size() + " cells (undoable)");
            }

            public void clearPreview() {
                grid.setPreview(null, null);
            }

            public void setAutoUpdate(Autofill.Options o, boolean on) {
                autoUpdateOptions = on ? o : null;
                lastAutoUpdateMs = System.currentTimeMillis();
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

    private static final class ColourIcon implements Icon {
        final Color c;

        ColourIcon(Color c) {
            this.c = c;
        }

        public void paintIcon(Component comp, Graphics g, int x, int y) {
            g.setColor(c);
            g.fillRect(x, y + 2, 10, 10);
            g.setColor(AutotunePalette.muted());
            g.drawRect(x, y + 2, 10, 10);
        }

        public int getIconWidth() {
            return 14;
        }

        public int getIconHeight() {
            return 14;
        }
    }
}
