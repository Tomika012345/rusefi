package com.rusefi.ui.widgets.tune.autotune;

import com.opensr5.ini.GaugeCategoryModel;
import com.opensr5.ini.GaugeModel;
import com.opensr5.ini.IniFileModel;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Arc2D;
import java.util.*;
import java.util.List;
import java.util.prefs.Preferences;

/**
 * A row of 104 px gauge tiles in a calm palette. Left-click a tile to pick its signal (search all
 * channels, recent, autotune values, mapped signals, the INI's gauge categories with their ranges
 * and warning/danger limits), its style and the number of gauges. Saved per firmware signature.
 */
public final class GaugeRow extends JPanel {
    public enum Style {DIGITAL("Digital + 10 s trend"), ARC("Arc"), BAR("Bar"), LAMBDA_VS_TARGET("Lambda vs target"), STATUS("Status");
        final String label;

        Style(String label) {
            this.label = label;
        }
    }

    /** Values computed by the autotuner rather than read from the ECU */
    public static final String AT_LAMBDA_VS_TARGET = "@λ vs target";
    public static final String AT_VE_ERROR = "@VE error";
    public static final String AT_STATUS = "@Autotune status";
    public static final String AT_COVERAGE = "@Tuned cells";
    /** Saved gauge sets; renamed when the defaults dropped RPM, load and TPS, so older sets start over. */
    private static final String SPECS_KEY = "specs.v2";

    static final class Spec {
        String channel;
        String title;
        String units = "";
        double low = 0;
        double high = 100;
        double lowWarn = Double.NaN, highWarn = Double.NaN, lowDanger = Double.NaN, highDanger = Double.NaN;
        int decimals = 1;
        Style style = Style.DIGITAL;

        String encode() {
            return String.join("|", channel, title, units, d(low), d(high), d(lowWarn), d(highWarn), d(lowDanger), d(highDanger),
                Integer.toString(decimals), style.name());
        }

        static String d(double v) {
            return Double.toString(v);
        }

        static Spec decode(String s) {
            try {
                String[] p = s.split("\\|", -1);
                Spec x = new Spec();
                x.channel = p[0];
                x.title = p[1];
                x.units = p[2];
                x.low = Double.parseDouble(p[3]);
                x.high = Double.parseDouble(p[4]);
                x.lowWarn = Double.parseDouble(p[5]);
                x.highWarn = Double.parseDouble(p[6]);
                x.lowDanger = Double.parseDouble(p[7]);
                x.highDanger = Double.parseDouble(p[8]);
                x.decimals = Integer.parseInt(p[9]);
                x.style = Style.valueOf(p[10]);
                return x;
            } catch (RuntimeException e) {
                return null;
            }
        }
    }

    private final List<Spec> specs = new ArrayList<>();
    private final List<Tile> tiles = new ArrayList<>();
    private final Deque<String> recent = new ArrayDeque<>();
    private IniFileModel ini;
    private String signature = "none";
    private Roles roles;
    private AutotuneSession session;
    private Map<String, Double> frame = Collections.emptyMap();
    private Runnable channelsChanged = () -> {
    };

    public GaugeRow() {
        super(new GridLayout(1, 0, 6, 0));
        setPreferredSize(new Dimension(600, 104));
    }

    public void setChannelsChanged(Runnable r) {
        channelsChanged = r;
    }

    public void configure(IniFileModel ini, Roles roles, AutotuneSession session) {
        this.ini = ini;
        this.roles = roles;
        this.session = session;
        signature = ini == null || ini.getSignature() == null ? "none" : ini.getSignature();
        load();
        rebuild();
    }

    public void setSession(AutotuneSession session) {
        this.session = session;
    }

    /** ECU channels the gauges read */
    public Set<String> channels() {
        Set<String> out = new LinkedHashSet<>();
        for (Spec s : specs) {
            if (!s.channel.startsWith("@")) {
                out.add(s.channel);
            }
        }
        return out;
    }

    public void update(Map<String, Double> frame) {
        this.frame = frame;
        for (Tile t : tiles) {
            t.push();
        }
        repaint();
    }

    private Preferences prefs() {
        return Preferences.userNodeForPackage(GaugeRow.class).node("gauges").node(Integer.toHexString(signature.hashCode()));
    }

    private void load() {
        specs.clear();
        String saved = prefs().get(SPECS_KEY, null);
        if (saved != null) {
            for (String s : saved.split("\n")) {
                Spec x = Spec.decode(s);
                if (x != null) {
                    specs.add(x);
                }
            }
        }
        if (specs.isEmpty()) {
            defaults();
        }
        recent.clear();
        String r = prefs().get("recent", "");
        for (String s : r.split("\n")) {
            if (!s.isEmpty()) {
                recent.addLast(s);
            }
        }
    }

    private void save() {
        StringBuilder sb = new StringBuilder();
        for (Spec s : specs) {
            sb.append(s.encode()).append('\n');
        }
        prefs().put(SPECS_KEY, sb.toString());
        prefs().put("recent", String.join("\n", recent));
    }

    private void defaults() {
        specs.clear();
        // RPM, load and TPS show on Tuning's gauge strip and as the table's live dot
        specs.add(auto(AT_LAMBDA_VS_TARGET, Style.LAMBDA_VS_TARGET));
        specs.add(auto(AT_VE_ERROR, Style.DIGITAL));
        specs.add(auto(AT_STATUS, Style.STATUS));
        specs.add(auto(AT_COVERAGE, Style.DIGITAL));
        specs.removeIf(Objects::isNull);
    }

    private Spec auto(String channel, Style style) {
        Spec s = new Spec();
        s.channel = channel;
        s.title = channel.substring(1);
        s.style = style;
        if (AT_VE_ERROR.equals(channel)) {
            s.low = -20;
            s.high = 20;
            s.units = "%";
        } else if (AT_COVERAGE.equals(channel)) {
            s.units = "%";
            s.decimals = 0;
        }
        return s;
    }

    private Spec channelSpec(String channel, String title, Style style) {
        if (channel == null) {
            return null;
        }
        Spec s = new Spec();
        s.channel = channel;
        s.title = title;
        s.style = style;
        GaugeModel g = findGauge(channel);
        if (g != null) {
            fill(s, g);
            s.title = title;
        } else if (style == Style.ARC) {
            s.high = 8000;
            s.decimals = 0;
        }
        return s;
    }

    private GaugeModel findGauge(String channel) {
        if (ini == null || ini.getGauges() == null) {
            return null;
        }
        for (GaugeModel g : ini.getGauges().values()) {
            if (channel.equals(g.getChannel())) {
                return g;
            }
        }
        return null;
    }

    private static void fill(Spec s, GaugeModel g) {
        s.channel = g.getChannel();
        s.title = g.getTitle();
        s.units = g.getUnits() == null ? "" : g.getUnits();
        s.low = safe(g::getLowValue, 0);
        s.high = safe(g::getHighValue, 100);
        s.lowDanger = safe(g::getLowDangerValue, Double.NaN);
        s.highDanger = safe(g::getHighDangerValue, Double.NaN);
        s.lowWarn = safe(g::getLowWarningValue, Double.NaN);
        s.highWarn = safe(g::getHighWarningValue, Double.NaN);
        s.decimals = (int) safe(() -> g.getValueDecimalPlaces(), 1);
    }

    private interface D {
        double get();
    }

    private static double safe(D d, double fallback) {
        try {
            double v = d.get();
            return Double.isFinite(v) ? v : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private void rebuild() {
        removeAll();
        tiles.clear();
        for (int i = 0; i < specs.size(); i++) {
            Tile t = new Tile(i);
            tiles.add(t);
            add(t);
        }
        // as wide as its tiles: the row sits beside the lambda chart
        setPreferredSize(new Dimension(Math.max(1, specs.size()) * 110, 104));
        revalidate();
        repaint();
        channelsChanged.run();
    }

    double valueOf(Spec s) {
        if (s.channel.startsWith("@")) {
            if (session == null) {
                return Double.NaN;
            }
            switch (s.channel) {
                case AT_VE_ERROR:
                    double f = session.lastFactor();
                    return Double.isFinite(f) ? (f - 1) * 100 : Double.NaN;
                case AT_COVERAGE:
                    return new Coverage(session).tunedCellShare * 100;
                case AT_LAMBDA_VS_TARGET:
                    if (session.chart().isEmpty()) {
                        return Double.NaN;
                    }
                    return session.chart().peekLast().lambda;
                default:
                    return Double.NaN;
            }
        }
        Double v = frame.get(s.channel);
        return v == null ? Double.NaN : v;
    }

    private void choose(int index, Spec chosen) {
        Spec old = specs.get(index);
        chosen.style = old.style == Style.LAMBDA_VS_TARGET || old.style == Style.STATUS ? Style.DIGITAL : old.style;
        if (chosen.channel.equals(AT_LAMBDA_VS_TARGET)) {
            chosen.style = Style.LAMBDA_VS_TARGET;
        } else if (chosen.channel.equals(AT_STATUS)) {
            chosen.style = Style.STATUS;
        }
        specs.set(index, chosen);
        recent.remove(chosen.channel);
        recent.addFirst(chosen.channel);
        while (recent.size() > 8) {
            recent.removeLast();
        }
        save();
        rebuild();
    }

    private Spec specFor(String channel) {
        if (channel.startsWith("@")) {
            return auto(channel, Style.DIGITAL);
        }
        GaugeModel g = findGauge(channel);
        Spec s = new Spec();
        s.channel = channel;
        s.title = channel;
        if (g != null) {
            fill(s, g);
        }
        return s;
    }

    private void showMenu(int index, Component c, int x, int y) {
        JPopupMenu menu = new JPopupMenu();
        JTextField search = new JTextField(18);
        search.setToolTipText("Search all channels");
        JMenu results = new JMenu("Search results");
        search.getDocument().addDocumentListener(new DocumentListener() {
            void run() {
                results.removeAll();
                String q = search.getText().trim().toLowerCase(Locale.ROOT);
                if (q.isEmpty() || ini == null) {
                    return;
                }
                int n = 0;
                for (String ch : new TreeSet<>(ini.getAllOutputChannels().keySet())) {
                    if (ch.toLowerCase(Locale.ROOT).contains(q) && n++ < 40) {
                        results.add(item(index, ch, ch));
                    }
                }
                results.setText("Search results (" + Math.min(n, 40) + ")");
            }

            public void insertUpdate(DocumentEvent e) {
                run();
            }

            public void removeUpdate(DocumentEvent e) {
                run();
            }

            public void changedUpdate(DocumentEvent e) {
                run();
            }
        });
        JPanel searchRow = new JPanel(new BorderLayout(4, 0));
        searchRow.add(new JLabel(" Search "), BorderLayout.WEST);
        searchRow.add(search);
        menu.add(searchRow);
        menu.add(results);
        if (!recent.isEmpty()) {
            JMenu m = new JMenu("Recent");
            for (String r : recent) {
                m.add(item(index, r, r.startsWith("@") ? r.substring(1) : r));
            }
            menu.add(m);
        }
        JMenu at = new JMenu("Autotune values");
        for (String a : new String[]{AT_LAMBDA_VS_TARGET, AT_VE_ERROR, AT_STATUS, AT_COVERAGE}) {
            at.add(item(index, a, a.substring(1)));
        }
        menu.add(at);
        if (roles != null) {
            JMenu mapped = new JMenu("Mapped signals");
            for (Map.Entry<Roles.Role, String> e : roles.all().entrySet()) {
                mapped.add(item(index, e.getValue(), e.getKey().alias + " — " + e.getValue()));
            }
            menu.add(mapped);
        }
        if (ini != null && ini.getGaugeCategories() != null && !ini.getGaugeCategories().isEmpty()) {
            JMenu cats = new JMenu("Gauge categories");
            for (GaugeCategoryModel cat : ini.getGaugeCategories().values()) {
                JMenu m = new JMenu(cat.getName());
                for (GaugeModel g : cat.getGauges()) {
                    JMenuItem it = new JMenuItem(g.getTitle() + "  (" + g.getChannel() + ")");
                    it.addActionListener(e -> {
                        Spec s = new Spec();
                        fill(s, g);
                        choose(index, s);
                    });
                    m.add(it);
                }
                cats.add(m);
            }
            menu.add(cats);
        }
        menu.addSeparator();
        JMenu style = new JMenu("Style");
        for (Style st : Style.values()) {
            JMenuItem it = new JRadioButtonMenuItem(st.label, specs.get(index).style == st);
            it.addActionListener(e -> {
                specs.get(index).style = st;
                save();
                rebuild();
            });
            style.add(it);
        }
        menu.add(style);
        JMenu count = new JMenu("Number of gauges");
        for (int n = 5; n <= 10; n++) {
            int nn = n;
            JMenuItem it = new JRadioButtonMenuItem(Integer.toString(n), specs.size() == n);
            it.addActionListener(e -> {
                while (specs.size() < nn) {
                    specs.add(auto(AT_VE_ERROR, Style.DIGITAL));
                }
                while (specs.size() > nn) {
                    specs.remove(specs.size() - 1);
                }
                save();
                rebuild();
            });
            count.add(it);
        }
        menu.add(count);
        JMenuItem reset = new JMenuItem("Reset gauges");
        reset.addActionListener(e -> {
            defaults();
            save();
            rebuild();
        });
        menu.add(reset);
        menu.show(c, x, y);
        SwingUtilities.invokeLater(search::requestFocusInWindow);
    }

    private JMenuItem item(int index, String channel, String text) {
        JMenuItem it = new JMenuItem(text);
        it.addActionListener(e -> choose(index, specFor(channel)));
        return it;
    }

    private final class Tile extends JComponent {
        final int index;
        final Deque<double[]> trend = new ArrayDeque<>();

        Tile(int index) {
            this.index = index;
            setPreferredSize(new Dimension(104, 104));
            setToolTipText("Click to change this gauge");
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    showMenu(index, Tile.this, e.getX(), e.getY());
                }
            });
        }

        void push() {
            double t = System.currentTimeMillis() / 1000.0;
            double v = valueOf(specs.get(index));
            if (Double.isFinite(v)) {
                trend.addLast(new double[]{t, v});
            }
            while (!trend.isEmpty() && trend.peekFirst()[0] < t - 10) {
                trend.removeFirst();
            }
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            Spec s = specs.get(index);
            double v = valueOf(s);
            Color zone = zone(s, v);
            g.setColor(AutotunePalette.surface());
            g.fillRoundRect(0, 0, w - 1, h - 1, 10, 10);
            g.setColor(zone == null ? AutotunePalette.border() : zone);
            g.drawRoundRect(0, 0, w - 1, h - 1, 10, 10);
            g.setColor(AutotunePalette.muted());
            g.setFont(getFont().deriveFont(10f));
            String title = s.title == null ? s.channel : s.title;
            g.drawString(clip(g, title, w - 8), 5, 12);
            String text = Double.isFinite(v) ? String.format(Locale.ROOT, "%." + Math.max(0, Math.min(4, s.decimals)) + "f", v) : "—";
            switch (s.style) {
                case STATUS: {
                    ExclusionFilter.Reason r = session == null ? ExclusionFilter.Reason.PAUSED : session.lastReason();
                    boolean learning = session != null && session.isRunning() && r == null;
                    g.setColor(learning ? new Color(0x2e7d32) : r == null ? AutotunePalette.muted() : r.colour.darker()); // [tag:fixed_color] status/data colour with the same meaning in every theme
                    g.setFont(getFont().deriveFont(Font.BOLD, 12f));
                    String st = learning ? "LEARNING" : r == null ? "—" : r.label;
                    drawWrapped(g, st, 5, h / 2, w - 10);
                    break;
                }
                case LAMBDA_VS_TARGET: {
                    AutotuneSession.Point p = session == null || session.chart().isEmpty() ? null : session.chart().peekLast();
                    double lam = p == null ? Double.NaN : p.lambda, tgt = p == null ? Double.NaN : p.target;
                    g.setFont(getFont().deriveFont(Font.BOLD, 20f));
                    g.setColor(AutotunePalette.text());
                    g.drawString(Double.isFinite(lam) ? String.format(Locale.ROOT, "%.3f", lam) : "—", 6, 44);
                    g.setFont(getFont().deriveFont(11f));
                    g.setColor(AutotunePalette.muted());
                    g.drawString(Double.isFinite(tgt) ? String.format(Locale.ROOT, "target %.3f", tgt) : "", 6, 60);
                    if (Double.isFinite(lam) && Double.isFinite(tgt) && tgt > 0) {
                        double err = (lam / tgt - 1) * 100;
                        int cx = w / 2, bw = w - 12;
                        g.setColor(AutotunePalette.track());
                        g.fillRect(6, h - 22, bw, 10);
                        int dx = (int) Math.max(-bw / 2, Math.min(bw / 2, err / 10 * bw / 2));
                        g.setColor(Math.abs(err) < 2 ? new Color(0x66bb6a) : err > 0 ? new Color(0xef9a9a) : new Color(0x90caf9)); // [tag:fixed_color] status/data colour with the same meaning in every theme
                        g.fillRect(Math.min(cx, cx + dx), h - 22, Math.abs(dx) + 1, 10);
                        g.setColor(AutotunePalette.muted());
                        g.drawLine(cx, h - 25, cx, h - 9);
                        g.setFont(getFont().deriveFont(10f));
                        g.drawString(String.format(Locale.ROOT, "%+.1f %% %s", err, err > 0 ? "lean" : "rich"), 6, h - 26);
                    }
                    break;
                }
                case ARC: {
                    int d = Math.min(w - 16, h - 28);
                    int x0 = (w - d) / 2, y0 = 18;
                    g.setStroke(new BasicStroke(8f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
                    g.setColor(AutotunePalette.track());
                    g.draw(new Arc2D.Double(x0, y0, d, d, 210, -240, Arc2D.OPEN));
                    double f = frac(s, v);
                    g.setColor(zone == null ? new Color(0x64b5f6) : zone); // [tag:fixed_color] status/data colour with the same meaning in every theme
                    g.draw(new Arc2D.Double(x0, y0, d, d, 210, -240 * f, Arc2D.OPEN));
                    g.setFont(getFont().deriveFont(Font.BOLD, 16f));
                    g.setColor(AutotunePalette.text());
                    int tw = g.getFontMetrics().stringWidth(text);
                    g.drawString(text, (w - tw) / 2, y0 + d / 2 + 8);
                    g.setFont(getFont().deriveFont(9f));
                    g.setColor(AutotunePalette.muted());
                    tw = g.getFontMetrics().stringWidth(s.units);
                    g.drawString(s.units, (w - tw) / 2, y0 + d / 2 + 20);
                    break;
                }
                case BAR: {
                    g.setFont(getFont().deriveFont(Font.BOLD, 18f));
                    g.setColor(AutotunePalette.text());
                    g.drawString(text, 6, 44);
                    g.setFont(getFont().deriveFont(10f));
                    g.setColor(AutotunePalette.muted());
                    g.drawString(s.units, 6, 58);
                    g.setColor(AutotunePalette.track());
                    g.fillRoundRect(6, h - 26, w - 12, 14, 6, 6);
                    g.setColor(zone == null ? new Color(0x81c784) : zone); // [tag:fixed_color] status/data colour with the same meaning in every theme
                    g.fillRoundRect(6, h - 26, (int) ((w - 12) * frac(s, v)), 14, 6, 6);
                    break;
                }
                default: {
                    g.setFont(getFont().deriveFont(Font.BOLD, 20f));
                    g.setColor(AutotunePalette.text());
                    g.drawString(text, 6, 42);
                    g.setFont(getFont().deriveFont(10f));
                    g.setColor(AutotunePalette.muted());
                    g.drawString(s.units, 6 + 4 + g.getFontMetrics(getFont().deriveFont(Font.BOLD, 20f)).stringWidth(text), 42);
                    drawTrend(g, s, 6, 52, w - 12, h - 58);
                }
            }
            g.dispose();
        }

        private void drawTrend(Graphics2D g, Spec s, int x, int y, int w, int h) {
            if (trend.size() < 2) {
                return;
            }
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            for (double[] p : trend) {
                lo = Math.min(lo, p[1]);
                hi = Math.max(hi, p[1]);
            }
            if (hi - lo < 1e-9) {
                hi = lo + 1;
            }
            double t1 = trend.peekLast()[0], t0 = t1 - 10;
            java.awt.geom.Path2D path = new java.awt.geom.Path2D.Double();
            boolean first = true;
            for (double[] p : trend) {
                double px = x + (p[0] - t0) / 10 * w, py = y + h - (p[1] - lo) / (hi - lo) * h;
                if (first) {
                    path.moveTo(px, py);
                    first = false;
                } else {
                    path.lineTo(px, py);
                }
            }
            g.setColor(new Color(0x90caf9)); // [tag:fixed_color] status/data colour with the same meaning in every theme
            g.setStroke(new BasicStroke(1.5f));
            g.draw(path);
        }
    }

    private static double frac(Spec s, double v) {
        if (!Double.isFinite(v) || s.high <= s.low) {
            return 0;
        }
        return Math.max(0, Math.min(1, (v - s.low) / (s.high - s.low)));
    }

    private static Color zone(Spec s, double v) {
        if (!Double.isFinite(v)) {
            return null;
        }
        if ((Double.isFinite(s.highDanger) && v >= s.highDanger) || (Double.isFinite(s.lowDanger) && v <= s.lowDanger)) {
            return new Color(0xe57373); // [tag:fixed_color] status/data colour with the same meaning in every theme
        }
        if ((Double.isFinite(s.highWarn) && v >= s.highWarn) || (Double.isFinite(s.lowWarn) && v <= s.lowWarn)) {
            return new Color(0xffb74d); // [tag:fixed_color] status/data colour with the same meaning in every theme
        }
        return null;
    }

    private static String clip(Graphics2D g, String s, int width) {
        if (g.getFontMetrics().stringWidth(s) <= width) {
            return s;
        }
        while (s.length() > 1 && g.getFontMetrics().stringWidth(s + "…") > width) {
            s = s.substring(0, s.length() - 1);
        }
        return s + "…";
    }

    private static void drawWrapped(Graphics2D g, String text, int x, int y, int width) {
        FontMetrics fm = g.getFontMetrics();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (fm.stringWidth(line + " " + word) > width && line.length() > 0) {
                g.drawString(line.toString(), x, y);
                y += fm.getHeight();
                line.setLength(0);
            }
            line.append(line.length() == 0 ? "" : " ").append(word);
        }
        g.drawString(line.toString(), x, y);
    }
}
