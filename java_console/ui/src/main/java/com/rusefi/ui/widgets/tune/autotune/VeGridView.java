package com.rusefi.ui.widgets.tune.autotune;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The VE grid: soft heat map or tuning-status colours, live position ring, lock / auto-lock / drift
 * overlays, previews (autofill, smoothing) and lambda delay test frames. High load is at the top.
 * Click or drag selects, double-click sets a value, right-click opens the cell menu.
 */
public final class VeGridView extends JComponent {
    public enum Show {VE("VE table"), TARGET("Target λ/AFR table"), DELAY("Lambda delay (ms)");
        final String label;

        Show(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public enum Colours {VE("VE colours"), TUNING("Tuning colours");
        final String label;

        Colours(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public interface Actions {
        void doubleClicked(int r, int c);

        void popup(MouseEvent e, List<int[]> selection);

        void selectionChanged(List<int[]> selection);
    }

    static final Color[] STATUS_COLOUR = new Color[VeLearner.Status.values().length];

    static {
        STATUS_COLOUR[VeLearner.Status.NO_DATA.ordinal()] = new Color(0xeceff1); // [tag:fixed_color] status/data colour with the same meaning in every theme
        STATUS_COLOUR[VeLearner.Status.ESTIMATED.ordinal()] = new Color(0xe1d5f0); // [tag:fixed_color] status/data colour with the same meaning in every theme
        STATUS_COLOUR[VeLearner.Status.LEARNING.ordinal()] = new Color(0xffe0a3); // [tag:fixed_color] status/data colour with the same meaning in every theme
        STATUS_COLOUR[VeLearner.Status.NEARLY.ordinal()] = new Color(0xd7efc2); // [tag:fixed_color] status/data colour with the same meaning in every theme
        STATUS_COLOUR[VeLearner.Status.TUNED.ordinal()] = new Color(0x9fd8a0); // [tag:fixed_color] status/data colour with the same meaning in every theme
        STATUS_COLOUR[VeLearner.Status.AT_LIMIT.ordinal()] = new Color(0xffc09f); // [tag:fixed_color] status/data colour with the same meaning in every theme
        STATUS_COLOUR[VeLearner.Status.LOCKED.ordinal()] = new Color(0xb9d3ee); // [tag:fixed_color] status/data colour with the same meaning in every theme
        STATUS_COLOUR[VeLearner.Status.AUTO_LOCKED.ordinal()] = new Color(0xb9d3ee); // [tag:fixed_color] status/data colour with the same meaning in every theme
        STATUS_COLOUR[VeLearner.Status.DRIFTING.ordinal()] = new Color(0xffd8b0); // [tag:fixed_color] status/data colour with the same meaning in every theme
    }

    public static Color statusColour(VeLearner.Status s) {
        return STATUS_COLOUR[s.ordinal()];
    }

    private AutotuneSession session;
    private double[][] target;
    private double[][] delayPreview;
    private boolean[][] delayMeasured;
    private Map<String, Double> preview = new LinkedHashMap<>();
    private double[][] plusMinus;
    private Show show = Show.VE;
    private Colours colours = Colours.VE;
    private boolean afrDisplay;
    private final List<int[]> selection = new ArrayList<>();
    private int[] anchor;
    private Actions actions;
    private static final int LABEL_W = 44;
    private static final int LABEL_H = 20;

    public VeGridView() {
        setPreferredSize(new Dimension(640, 380));
        setFocusable(true);
        ToolTipManager.sharedInstance().registerComponent(this);
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                requestFocusInWindow();
                int[] rc = cellAt(e.getPoint());
                if (rc == null) {
                    return;
                }
                if (SwingUtilities.isRightMouseButton(e)) {
                    if (!contains(rc)) {
                        select(rc, rc, false);
                    }
                    if (actions != null) {
                        actions.popup(e, new ArrayList<>(selection));
                    }
                    return;
                }
                if (e.getClickCount() == 2 && actions != null) {
                    actions.doubleClicked(rc[0], rc[1]);
                    return;
                }
                anchor = rc;
                select(rc, rc, e.isShiftDown() || e.isControlDown());
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                int[] rc = cellAt(e.getPoint());
                if (rc != null && anchor != null && SwingUtilities.isLeftMouseButton(e)) {
                    select(anchor, rc, false);
                }
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
    }

    public void setActions(Actions actions) {
        this.actions = actions;
    }

    public void setSession(AutotuneSession session, double[][] target) {
        this.session = session;
        this.target = target;
        selection.clear();
        preview.clear();
        plusMinus = null;
        delayPreview = null;
        repaint();
    }

    public void setShow(Show show) {
        this.show = show;
        repaint();
    }

    public Show shown() {
        return show;
    }

    public void setColours(Colours colours) {
        this.colours = colours;
        repaint();
    }

    public void setAfrDisplay(boolean afr) {
        this.afrDisplay = afr;
        repaint();
    }

    public void setPreview(Map<int[], Double> values, double[][] plusMinus) {
        preview.clear();
        if (values != null) {
            for (Map.Entry<int[], Double> e : values.entrySet()) {
                preview.put(key(e.getKey()[0], e.getKey()[1]), e.getValue());
            }
        }
        this.plusMinus = plusMinus;
        repaint();
    }

    public void setDelayPreview(double[][] deadTime, boolean[][] measured) {
        delayPreview = deadTime;
        delayMeasured = measured;
        repaint();
    }

    public double[][] delayPreview() {
        return delayPreview;
    }

    public List<int[]> selection() {
        return new ArrayList<>(selection);
    }

    public void selectAll() {
        if (session == null) {
            return;
        }
        VeLearner l = session.learner();
        select(new int[]{0, 0}, new int[]{l.rows - 1, l.cols - 1}, false);
    }

    private static String key(int r, int c) {
        return r + ":" + c;
    }

    private boolean contains(int[] rc) {
        for (int[] s : selection) {
            if (s[0] == rc[0] && s[1] == rc[1]) {
                return true;
            }
        }
        return false;
    }

    private void select(int[] a, int[] b, boolean add) {
        if (!add) {
            selection.clear();
        }
        for (int r = Math.min(a[0], b[0]); r <= Math.max(a[0], b[0]); r++) {
            for (int c = Math.min(a[1], b[1]); c <= Math.max(a[1], b[1]); c++) {
                int[] rc = {r, c};
                if (!contains(rc)) {
                    selection.add(rc);
                }
            }
        }
        repaint();
        if (actions != null) {
            actions.selectionChanged(new ArrayList<>(selection));
        }
    }

    private Rectangle area() {
        return new Rectangle(LABEL_W, 2, Math.max(1, getWidth() - LABEL_W - 2), Math.max(1, getHeight() - LABEL_H - 4));
    }

    private int[] cellAt(Point p) {
        if (session == null) {
            return null;
        }
        VeLearner l = session.learner();
        Rectangle a = area();
        if (!a.contains(p)) {
            return null;
        }
        int c = (int) ((p.x - a.x) / (a.width / (double) l.cols));
        int rowFromTop = (int) ((p.y - a.y) / (a.height / (double) l.rows));
        return new int[]{l.rows - 1 - Math.min(l.rows - 1, rowFromTop), Math.min(l.cols - 1, c)};
    }

    double displayValue(int r, int c) {
        VeLearner l = session.learner();
        switch (show) {
            case TARGET:
                return target == null ? Double.NaN : target[r][c] * (afrDisplay ? 14.7 : 1);
            case DELAY: {
                double[][] d = delayPreview != null ? delayPreview : session.delay().table();
                double dead = d != null ? d[r][c] : session.delay().formulaDeadTime(l.rpmAxis[c], l.loadAxis[r]);
                return dead * 1000;
            }
            default:
                Double p = preview.get(key(r, c));
                return p != null ? p : l.value(r, c);
        }
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        int[] rc = cellAt(e.getPoint());
        if (rc == null) {
            return null;
        }
        if (show == Show.DELAY) {
            return delayTooltip(session, rc[0], rc[1], delayPreview);
        }
        return cellTooltip(session, rc[0], rc[1], preview.get(key(rc[0], rc[1])), plusMinus);
    }

    /** A delay cell: position, the dead time shown and in use, and the cell's delay tests. */
    public static String delayTooltip(AutotuneSession session, int r, int c, double[][] shown) {
        VeLearner l = session.learner();
        StringBuilder sb = new StringBuilder("<html>");
        sb.append(String.format(Locale.ROOT, "<b>%.0f rpm / %.0f load</b><br>", l.rpmAxis[c], l.loadAxis[r]));
        if (shown != null) {
            sb.append(String.format(Locale.ROOT, "Shown: %.0f ms<br>", shown[r][c] * 1000));
        }
        sb.append(String.format(Locale.ROOT, "In use: %.0f ms + lag %.0f ms (%s)",
            session.delay().deadTime(l.rpmAxis[c], l.loadAxis[r]) * 1000, session.delay().lag() * 1000, session.delay().source()));
        DelayTester t = session.delayTester();
        if (t != null && !t.results(r, c).isEmpty()) {
            sb.append(String.format(Locale.ROOT, "<br>Delay tests: %d", t.results(r, c).size()));
            for (DelayTester.Measurement m : t.results(r, c)) {
                sb.append(String.format(Locale.ROOT, "<br>&nbsp;%s: %.0f ms + lag %.0f ms", m.type, m.deadTime * 1000, m.lag * 1000));
            }
        }
        return sb.append("</html>").toString();
    }

    /** The cell's tooltip: position, VE against the session start, status, statistics, delay tests. */
    public static String cellTooltip(AutotuneSession session, int r, int c, Double p, double[][] plusMinus) {
        VeLearner l = session.learner();
        StringBuilder sb = new StringBuilder("<html>");
        sb.append(String.format(Locale.ROOT, "<b>%.0f rpm / %.0f load</b><br>", l.rpmAxis[c], l.loadAxis[r]));
        sb.append(String.format(Locale.ROOT, "VE %.2f (start %.2f, %+.1f %%)<br>", l.value(r, c), l.original(r, c),
            (l.value(r, c) / l.original(r, c) - 1) * 100));
        if (p != null) {
            sb.append(String.format(Locale.ROOT, "<i>Preview %.2f</i>", p));
            if (plusMinus != null && Double.isFinite(plusMinus[r][c])) {
                sb.append(String.format(Locale.ROOT, " <i>± %.1f %%</i>", plusMinus[r][c]));
            }
            sb.append("<br>");
        }
        VeLearner.Status s = l.status(r, c);
        sb.append("Status: ").append(s.label);
        double avg = l.averageFactor(r, c);
        if (Double.isFinite(avg)) {
            sb.append(String.format(Locale.ROOT, "<br>Remaining error %+.1f %% · confidence %.0f %%",
                (avg - 1) * 100, l.confidence(r, c) * 100));
            sb.append(String.format(Locale.ROOT, "<br>Hits %.0f of %.0f · samples %.0f",
                l.hitSum(r, c), l.hitsForFullConfidence(), l.weightSum(r, c)));
        }
        if (l.authority(r, c) != 1) {
            sb.append(String.format(Locale.ROOT, "<br>Authority %.0f %%", l.authority(r, c) * 100));
        }
        if (!l.isAllowed(r, c)) {
            sb.append("<br>Outside the allowed area");
        }
        return sb.append("</html>").toString();
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(getBackground() == null ? AutotunePalette.surface() : getBackground());
        g.fillRect(0, 0, getWidth(), getHeight());
        if (session == null) {
            g.setColor(AutotunePalette.muted());
            g.drawString("No VE table", 20, 30);
            g.dispose();
            return;
        }
        VeLearner l = session.learner();
        Rectangle a = area();
        double cw = a.width / (double) l.cols, ch = a.height / (double) l.rows;
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        for (int r = 0; r < l.rows; r++) {
            for (int c = 0; c < l.cols; c++) {
                double v = displayValue(r, c);
                if (Double.isFinite(v)) {
                    min = Math.min(min, v);
                    max = Math.max(max, v);
                }
            }
        }
        Font font = getFont().deriveFont(Math.max(9f, Math.min(13f, (float) Math.min(cw / 4.2, ch / 1.9))));
        Font italic = font.deriveFont(Font.ITALIC);
        Font bold = font.deriveFont(Font.BOLD);
        FontMetrics fm = g.getFontMetrics(font);
        DelayTester tester = session.delayTester();
        int needed = session.settings().testsPerCell;

        for (int r = 0; r < l.rows; r++) {
            for (int c = 0; c < l.cols; c++) {
                int x = a.x + (int) Math.round(c * cw), y = a.y + (int) Math.round((l.rows - 1 - r) * ch);
                int w = (int) Math.round((c + 1) * cw) - (int) Math.round(c * cw);
                int h = (int) Math.round((l.rows - r) * ch) - (int) Math.round((l.rows - 1 - r) * ch);
                double v = displayValue(r, c);
                VeLearner.Status s = l.status(r, c);
                Color fill;
                if (colours == Colours.TUNING && show == Show.VE) {
                    fill = statusColour(s);
                    if (s == VeLearner.Status.LEARNING) {
                        // shaded by progress: pale to stronger amber
                        float k = (float) l.confidence(r, c);
                        fill = mix(new Color(0xfff3d6), new Color(0xffc861), k); // [tag:fixed_color] status/data colour with the same meaning in every theme
                    }
                } else {
                    fill = heat(max > min ? (v - min) / (max - min) : 0.5);
                }
                g.setColor(fill);
                g.fillRect(x, y, w, h);
                g.setColor(new Color(0, 0, 0, 30)); // [tag:fixed_color] status/data colour with the same meaning in every theme
                g.drawRect(x, y, w, h);

                if (show == Show.VE) {
                    if (s == VeLearner.Status.LOCKED || s == VeLearner.Status.AUTO_LOCKED) {
                        g.setColor(new Color(0x3f6fb5)); // [tag:fixed_color] status/data colour with the same meaning in every theme
                        g.setStroke(new BasicStroke(2f));
                        g.drawRect(x + 3, y + 3, w - 6, h - 6);
                        if (s == VeLearner.Status.AUTO_LOCKED) {
                            g.setFont(bold.deriveFont(9f));
                            g.drawString("A", x + w - 11, y + 12);
                        }
                    }
                    if (s == VeLearner.Status.DRIFTING) {
                        g.setColor(new Color(0xef6c00)); // [tag:fixed_color] status/data colour with the same meaning in every theme
                        g.setStroke(new BasicStroke(2.5f));
                        g.drawRect(x + 2, y + 2, w - 4, h - 4);
                        g.setFont(bold.deriveFont(11f));
                        g.drawString("!", x + w - 9, y + 13);
                    }
                    if (!l.isAllowed(r, c)) {
                        g.setColor(new Color(0, 0, 0, 60)); // [tag:fixed_color] status/data colour with the same meaning in every theme
                        g.setStroke(new BasicStroke(1f));
                        g.drawLine(x, y + h, x + w, y);
                    }
                }
                if (tester != null && tester.isTested(r, c) && show == Show.DELAY) {
                    DelayTester.CellState ts = tester.state(r, c, needed);
                    g.setColor(ts == DelayTester.CellState.ENOUGH ? new Color(0x2e7d32) : ts == DelayTester.CellState.SOME ? new Color(0xf9a825) : new Color(0xc62828)); // [tag:fixed_color] status/data colour with the same meaning in every theme
                    g.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 1f, new float[]{4, 3}, 0));
                    g.drawRect(x + 1, y + 1, w - 3, h - 3);
                }

                String text = Double.isFinite(v) ? String.format(Locale.ROOT, show == Show.DELAY ? "%.0f" : show == Show.TARGET ? (afrDisplay ? "%.1f" : "%.3f") : "%.1f", v) : "";
                boolean isPreview = show == Show.VE && preview.containsKey(key(r, c));
                boolean measured = show == Show.DELAY && delayMeasured != null && delayMeasured[r][c];
                boolean fitted = show == Show.DELAY && delayPreview != null && !measured;
                g.setFont(isPreview || fitted ? italic : measured ? bold : font);
                g.setColor(isPreview ? new Color(0x5e35b1) : new Color(0x263238)); // [tag:fixed_color] status/data colour with the same meaning in every theme
                int tw = g.getFontMetrics().stringWidth(text);
                g.drawString(text, x + (w - tw) / 2, y + (h + fm.getAscent()) / 2 - 2);
            }
        }

        // selection
        g.setStroke(new BasicStroke(1.5f));
        g.setColor(new Color(0x1565c0)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        for (int[] rc : selection) {
            int x = a.x + (int) Math.round(rc[1] * cw), y = a.y + (int) Math.round((l.rows - 1 - rc[0]) * ch);
            g.setColor(new Color(0x1565c0, false)); // [tag:fixed_color] status/data colour with the same meaning in every theme
            g.setColor(new Color(21, 101, 192, 45)); // [tag:fixed_color] status/data colour with the same meaning in every theme
            g.fillRect(x, y, (int) Math.ceil(cw), (int) Math.ceil(ch));
        }

        // live position ring
        double[] pos = session.livePosition();
        if (pos != null && Double.isFinite(pos[0]) && Double.isFinite(pos[1])) {
            double px = a.x + (pos[0] + 0.5) * cw, py = a.y + (l.rows - 1 - pos[1] + 0.5) * ch;
            int rad = (int) Math.max(7, Math.min(cw, ch) * 0.32);
            g.setStroke(new BasicStroke(3f));
            g.setColor(new Color(255, 255, 255, 200)); // [tag:fixed_color] status/data colour with the same meaning in every theme
            g.drawOval((int) px - rad, (int) py - rad, 2 * rad, 2 * rad);
            g.setStroke(new BasicStroke(2f));
            g.setColor(session.lastReason() == null ? new Color(0x2e7d32) : new Color(0xd84315)); // [tag:fixed_color] status/data colour with the same meaning in every theme
            g.drawOval((int) px - rad, (int) py - rad, 2 * rad, 2 * rad);
        }

        // axis labels
        g.setFont(font.deriveFont(Math.min(11f, font.getSize2D())));
        g.setColor(AutotunePalette.muted());
        FontMetrics lm = g.getFontMetrics();
        for (int r = 0; r < l.rows; r++) {
            String t = String.format(Locale.ROOT, "%.0f", l.loadAxis[r]);
            int y = a.y + (int) Math.round((l.rows - 1 - r + 0.5) * ch) + lm.getAscent() / 2 - 1;
            g.drawString(t, LABEL_W - 6 - lm.stringWidth(t), y);
        }
        for (int c = 0; c < l.cols; c++) {
            String t = String.format(Locale.ROOT, "%.0f", l.rpmAxis[c]);
            int x = a.x + (int) Math.round((c + 0.5) * cw) - lm.stringWidth(t) / 2;
            g.drawString(t, x, a.y + a.height + lm.getAscent() + 3);
        }
        g.dispose();
    }

    public static Color mix(Color a, Color b, float k) {
        k = Math.max(0, Math.min(1, k));
        return new Color( // [tag:fixed_color] status/data colour with the same meaning in every theme
            Math.round(a.getRed() + (b.getRed() - a.getRed()) * k),
            Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * k),
            Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * k));
    }

    /** Soft pastel heat map: blue, green, yellow, rose. */
    public static Color heat(double t) {
        t = Math.max(0, Math.min(1, t));
        Color[] stops = {new Color(0xbfd7f2), new Color(0xc8ebd0), new Color(0xfbeeb8), new Color(0xf6c6c1)}; // [tag:fixed_color] status/data colour with the same meaning in every theme
        double p = t * (stops.length - 1);
        int i = Math.min(stops.length - 2, (int) p);
        return mix(stops[i], stops[i + 1], (float) (p - i));
    }
}
