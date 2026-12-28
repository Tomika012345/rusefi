package com.rusefi.redesign;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.GaugeModel;
import com.opensr5.ini.IniFileModel;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.*;
import java.util.List;
import java.util.prefs.Preferences;

/**
 * The dashboard's grid of classic gauges. A slot is selected by clicking it; a gauge picked in the
 * navigation tree goes into the selected slot (or the first empty one) and the selection moves on, so a
 * dashboard fills by clicking gauges one after another. Right-click a slot to empty it or reset the layout.
 * The layout is kept per user between runs.
 */
final class GaugeGrid extends JPanel {
    static final int COLUMNS = 6;
    static final int ROWS = 4;
    static final int SLOTS = COLUMNS * ROWS;
    private static final String PREF_KEY = "dashboardGauges";

    /** The starting layout: INI gauge names (the first one the INI has, per slot) and a short title. */
    private static final String[][] DEFAULTS = {
        {"RPM", "RPMGauge"},
        {"MAP", "MAPGauge"},
        {"Lambda", "lambda1Gauge", "Lambda1Gauge", "selectedAfrLambda1Gauge", "afr1Gauge"},
        {"Ignition", "correctedIgnAdvGauge", "ignitionAdvanceGauge"},
        {"Coolant", "CLTGauge"},
        {"Throttle", "TPSGauge"},
        {"Inj duty", "injectorDutyCycleGauge"},
        {"Battery", "VBattGauge"},
        {"Intake air", "IATGauge"},
        {"Inj pulse", "actualLastInjectionGauge"},
        {"Target AFR", "targetAFRGauge", "targetLambdaGauge"},
        {"Fuel corr", "totalFuelCorrectionGauge"},
        {"Dwell", "sparkDwellGauge", "dwellGauge"},
        {"Oil press", "oilPressureGauge", "OilPressGauge"},
        {"Fuel press", "fuelPressureLowGauge", "lowFuelPressureGauge"},
        {"Pedal", "pedalPositionGauge", "throttlePedalPositionGauge"},
        {"Idle", "idleAirValvePositionGauge", "idlePositionGauge"},
        {"ETB", "etb1DutyCycleGauge", "etbDutyGauge"},
        {"Boost tgt", "boostControlTargetGauge"},
        {"Boost out", "boostOutputGauge"},
        {"Knock", "knockLevelGauge", "knock1Gauge"},
        {"VVT", "vvtPositionB1IGauge", "vvtPosition1Gauge"},
        {"Speed", "vehicleSpeedKphGauge", "VSSGauge"},
        {"Trig errors", "triggerErrorsCounterGauge"},
    };

    private final LiveData data;
    private final Preferences prefs;
    private final String[] names = new String[SLOTS];
    private final Slot[] slots = new Slot[SLOTS];
    private final Map<String, String> shortTitles = new HashMap<>();
    private IniFileModel ini;
    private ConfigurationImage image;
    private int selected = -1;

    GaugeGrid(LiveData data, Preferences prefs) {
        super(new GridLayout(ROWS, COLUMNS, 0, 0));
        this.data = data;
        this.prefs = prefs;
        setBackground(Rd.BG);
        setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        for (String[] d : DEFAULTS) {
            for (int i = 1; i < d.length; i++) {
                shortTitles.put(d[i], d[0]);
            }
        }
        for (int i = 0; i < SLOTS; i++) {
            slots[i] = new Slot(i);
            add(slots[i]);
        }
    }

    void setModel(IniFileModel ini, ConfigurationImage image) {
        this.ini = ini;
        this.image = image;
        String saved = prefs == null ? null : prefs.get(PREF_KEY, null);
        if (saved != null) {
            String[] parts = saved.split(",", -1);
            for (int i = 0; i < SLOTS; i++) {
                names[i] = i < parts.length && !parts[i].isEmpty() ? parts[i] : null;
            }
        } else {
            fillDefaults();
        }
        rebuild();
    }

    /** Puts a gauge into the selected slot, or the first empty one, and selects the next slot. */
    void place(String gaugeName) {
        int target = selected;
        if (target < 0) {
            target = firstEmpty();
        }
        if (target < 0) {
            target = 0;
        }
        names[target] = gaugeName;
        slots[target].rebuild();
        select((target + 1) % SLOTS);
        save();
    }

    void refresh() {
        for (Slot s : slots) {
            s.refresh();
        }
    }

    String[] namesForTests() {
        return names.clone();
    }

    void selectForTests(int index) {
        select(index);
    }

    private void fillDefaults() {
        Arrays.fill(names, null);
        int i = 0;
        for (String[] d : DEFAULTS) {
            for (int k = 1; k < d.length && ini != null; k++) {
                if (ini.getGauge(d[k]) != null) {
                    names[i++] = d[k];
                    break;
                }
            }
        }
        // fill what the INI lacks from its own front page
        if (ini != null && ini.getFrontPage() != null) {
            for (String n : ini.getFrontPage().getGaugeNames()) {
                if (i >= SLOTS) {
                    break;
                }
                if (ini.getGauge(n) != null && !Arrays.asList(names).contains(n)) {
                    names[i++] = n;
                }
            }
        }
    }

    private void rebuild() {
        for (Slot s : slots) {
            s.rebuild();
        }
    }

    private int firstEmpty() {
        for (int i = 0; i < SLOTS; i++) {
            if (names[i] == null) {
                return i;
            }
        }
        return -1;
    }

    private void select(int index) {
        int old = selected;
        selected = index;
        if (old >= 0) {
            slots[old].repaint();
        }
        if (index >= 0) {
            slots[index].repaint();
        }
    }

    private void save() {
        if (prefs == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < SLOTS; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(names[i] == null ? "" : names[i]);
        }
        prefs.put(PREF_KEY, sb.toString());
    }

    private GaugeSpec spec(String name) {
        if (ini == null || name == null) {
            return null;
        }
        GaugeModel model = ini.getGauge(name);
        if (model == null) {
            return null;
        }
        GaugeSpec spec = GaugeSpec.of(model, ini, image, shortTitles.get(name));
        if ("°".equals(spec.units) && spec.max - spec.min > 100) {
            // the INI's ±100° timing gauges: show the range an engine runs in
            spec = spec.withRange(-10, 50);
        }
        return spec;
    }

    private final class Slot extends JPanel {
        private final int index;
        private ClassicGauge gauge;
        private MouseAdapter mouse;

        Slot(int index) {
            super(new BorderLayout());
            this.index = index;
            setBackground(Rd.BG);
            mouse = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (SwingUtilities.isRightMouseButton(e) || e.isPopupTrigger()) {
                        menu(e);
                    } else {
                        select(selected == index ? -1 : index);
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (e.isPopupTrigger()) {
                        menu(e);
                    }
                }
            };
            addMouseListener(mouse);
            setToolTipText("Click to select, then pick a gauge in the tree. Right-click for more.");
        }

        void rebuild() {
            removeAll();
            GaugeSpec spec = spec(names[index]);
            gauge = spec == null ? null : new ClassicGauge(spec, ClassicGauge.Style.SPORT);
            if (gauge != null) {
                data.want(spec.channel);
                // clicks on the gauge reach the slot
                gauge.addMouseListener(mouse);
                gauge.setToolTipText(spec.title + " (" + spec.channel + ")");
                add(gauge, BorderLayout.CENTER);
            }
            revalidate();
            repaint();
        }

        void refresh() {
            if (gauge != null) {
                gauge.setValue(data.value(gauge.spec().channel));
            }
        }

        private void menu(MouseEvent e) {
            select(index);
            JPopupMenu popup = new JPopupMenu();
            JMenuItem clear = new JMenuItem("Remove gauge");
            clear.setEnabled(names[index] != null);
            clear.addActionListener(a -> {
                names[index] = null;
                rebuild();
                save();
            });
            JMenuItem reset = new JMenuItem("Reset dashboard to defaults");
            reset.addActionListener(a -> {
                fillDefaults();
                GaugeGrid.this.rebuild();
                save();
            });
            popup.add(clear);
            popup.add(reset);
            popup.show(e.getComponent(), e.getX(), e.getY());
        }

        @Override
        protected void paintChildren(Graphics g) {
            super.paintChildren(g);
            if (selected == index) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setColor(Rd.ACCENT);
                g2.setStroke(new BasicStroke(2f));
                g2.drawRoundRect(2, 2, getWidth() - 5, getHeight() - 5, 8, 8);
                g2.dispose();
            }
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            if (names[index] == null || gauge == null) {
                Graphics2D g = (Graphics2D) graphics.create();
                Rd.text(g);
                g.setColor(Rd.LINE);
                g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 1f, new float[]{4f, 4f}, 0f));
                g.drawRoundRect(8, 8, getWidth() - 17, getHeight() - 17, 8, 8);
                g.setFont(Rd.ui(11.5f));
                FontMetrics fm = g.getFontMetrics();
                String text = names[index] == null ? "empty" : names[index] + " not in this INI";
                g.setColor(Rd.DISABLED);
                g.drawString(Rd.fit(text, fm, getWidth() - 24), (getWidth() - Math.min(fm.stringWidth(text), getWidth() - 24)) / 2, getHeight() / 2);
                g.dispose();
            }
        }
    }

    /** All INI gauges by category, for the navigation tree. */
    static Map<String, List<GaugeModel>> byCategory(IniFileModel ini) {
        Map<String, List<GaugeModel>> out = new LinkedHashMap<>();
        if (ini == null) {
            return out;
        }
        Set<String> listed = new HashSet<>();
        if (ini.getGaugeCategories() != null) {
            ini.getGaugeCategories().forEach((name, category) -> {
                List<GaugeModel> list = new ArrayList<>(category.getGauges());
                if (!list.isEmpty()) {
                    out.put(name, list);
                    for (GaugeModel m : list) {
                        listed.add(m.getName());
                    }
                }
            });
        }
        List<GaugeModel> other = new ArrayList<>();
        for (GaugeModel m : ini.getGauges().values()) {
            if (!listed.contains(m.getName())) {
                other.add(m);
            }
        }
        if (!other.isEmpty()) {
            out.put("Other", other);
        }
        return out;
    }
}
