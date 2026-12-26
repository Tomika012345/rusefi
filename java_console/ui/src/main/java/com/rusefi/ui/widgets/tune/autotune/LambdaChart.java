package com.rusefi.ui.widgets.tune.autotune;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Last 12 s of measured and target lambda. Periods when learning was off are shaded in the colour
 * of their reason, with a fixed legend in the top-left; delay test steps are marked.
 */
public final class LambdaChart extends JComponent {
    private AutotuneSession session;
    private boolean afr;

    public LambdaChart() {
        setPreferredSize(new Dimension(400, 120));
    }

    public void setSession(AutotuneSession session) {
        this.session = session;
        repaint();
    }

    private String mixtureReadout;
    private Color mixtureColour;
    private String veReadout;

    /**
     * The live readouts drawn in the chart's top-right corner: mixture against target (coloured when far
     * off; null for the usual text colour) and the VE error.
     */
    public void setReadouts(String mixture, Color mixtureColour, String ve) {
        boolean changed = !java.util.Objects.equals(mixture, mixtureReadout) || !java.util.Objects.equals(ve, veReadout)
            || !java.util.Objects.equals(mixtureColour, this.mixtureColour);
        this.mixtureReadout = mixture;
        this.mixtureColour = mixtureColour;
        this.veReadout = ve;
        if (changed) {
            repaint();
        }
    }

    public String mixtureReadoutForTests() {
        return mixtureReadout;
    }

    public void setAfr(boolean afr) {
        this.afr = afr;
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = getWidth(), h = getHeight();
        g.setColor(AutotunePalette.surface());
        g.fillRect(0, 0, w, h);
        g.setColor(AutotunePalette.border());
        g.drawRect(0, 0, w - 1, h - 1);
        if (session == null || session.chart().isEmpty()) {
            g.setColor(AutotunePalette.muted());
            g.drawString(afr ? "AFR chart" : "Lambda chart", 8, 16);
            paintReadouts(g, w);
            g.dispose();
            return;
        }
        List<AutotuneSession.Point> pts = new ArrayList<>(session.chart());
        double tEnd = pts.get(pts.size() - 1).time, tStart = tEnd - AutotuneSession.CHART_SECONDS;
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (AutotuneSession.Point p : pts) {
            for (double v : new double[]{p.lambda, p.target}) {
                if (Double.isFinite(v)) {
                    lo = Math.min(lo, v);
                    hi = Math.max(hi, v);
                }
            }
        }
        if (!Double.isFinite(lo)) {
            lo = 0.8;
            hi = 1.2;
        }
        double pad = Math.max(0.02, (hi - lo) * 0.15);
        lo -= pad;
        hi += pad;
        int left = 40, right = w - 6, top = 6, bottom = h - 6;

        // [tag:autotune_chart_shading] one translucent area per stretch with the same reason, and a thin
        // stronger edge along the bottom to tell reasons apart; spans, not per-sample bars, so no stripes
        Set<ExclusionFilter.Reason> seen = EnumSet.noneOf(ExclusionFilter.Reason.class);
        int i = 0;
        while (i < pts.size() - 1) {
            ExclusionFilter.Reason reason = pts.get(i).reason;
            int j = i;
            while (j < pts.size() - 1 && pts.get(j + 1).reason == reason) {
                j++;
            }
            if (reason != null) {
                int x0 = x(pts.get(i).time, tStart, left, right);
                int x1 = x(pts.get(Math.min(j + 1, pts.size() - 1)).time, tStart, left, right);
                Color c = reason.colour;
                g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 34));
                g.fillRect(x0, top, Math.max(1, x1 - x0), bottom - top);
                g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 150));
                g.fillRect(x0, bottom - 3, Math.max(1, x1 - x0), 3);
                seen.add(reason);
            }
            i = j + 1;
        }
        g.setStroke(new BasicStroke(1f));

        // grid labels
        g.setFont(getFont().deriveFont(10f));
        g.setColor(AutotunePalette.muted());
        for (double v : new double[]{lo + pad, (lo + hi) / 2, hi - pad}) {
            int yy = y(v, lo, hi, top, bottom);
            g.drawString(String.format(Locale.ROOT, afr ? "%.1f" : "%.2f", afr ? v * 14.7 : v), 4, yy + 4);
            g.setColor(AutotunePalette.track());
            g.drawLine(left, yy, right, yy);
            g.setColor(AutotunePalette.muted());
        }

        drawLine(g, pts, tStart, left, right, top, bottom, lo, hi, true, AutotunePalette.muted(), 1.5f);
        drawLine(g, pts, tStart, left, right, top, bottom, lo, hi, false, new Color(0x1565c0), 2f); // [tag:fixed_color] status/data colour with the same meaning in every theme

        // legend, fixed in the top-left
        int lx = left + 6, ly = top + 12;
        g.setFont(getFont().deriveFont(10f));
        g.setColor(new Color(0x1565c0)); // [tag:fixed_color] status/data colour with the same meaning in every theme
        g.drawString(afr ? "AFR" : "λ", lx, ly);
        g.setColor(AutotunePalette.muted());
        g.drawString("target", lx + 12, ly);
        lx += afr ? 64 : 52;
        for (ExclusionFilter.Reason r : seen) {
            Color c = r.colour;
            g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 60));
            g.fillRect(lx, ly - 8, 9, 9);
            g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 150));
            g.fillRect(lx, ly - 2, 9, 3);
            g.setColor(AutotunePalette.muted());
            g.drawString(r.label, lx + 12, ly);
            lx += 18 + g.getFontMetrics().stringWidth(r.label);
            if (lx > right - 80) {
                lx = left + 58;
                ly += 12;
            }
        }
        paintReadouts(g, w);
        g.dispose();
    }

    /** Mixture and VE error, right-aligned in the top-right corner on a translucent backing. */
    private void paintReadouts(Graphics2D g, int w) {
        if (mixtureReadout == null && veReadout == null) {
            return;
        }
        Font big = getFont().deriveFont(Font.BOLD, 13f);
        Font small = getFont().deriveFont(Font.BOLD, 11f);
        FontMetrics bm = g.getFontMetrics(big), sm = g.getFontMetrics(small);
        String a = mixtureReadout == null ? "" : mixtureReadout, b = veReadout == null ? "" : veReadout;
        int textWidth = Math.max(bm.stringWidth(a), sm.stringWidth(b));
        int boxW = textWidth + 14, boxH = bm.getHeight() + sm.getHeight() + 6;
        int x = w - boxW - 6, y = 6;
        Color surface = AutotunePalette.surface();
        g.setColor(new Color(surface.getRed(), surface.getGreen(), surface.getBlue(), 210));
        g.fillRoundRect(x, y, boxW, boxH, 8, 8);
        g.setColor(AutotunePalette.border());
        g.drawRoundRect(x, y, boxW, boxH, 8, 8);
        g.setFont(big);
        g.setColor(mixtureColour == null ? AutotunePalette.text() : mixtureColour);
        g.drawString(a, x + boxW - 7 - bm.stringWidth(a), y + 3 + bm.getAscent());
        g.setFont(small);
        g.setColor(AutotunePalette.muted());
        g.drawString(b, x + boxW - 7 - sm.stringWidth(b), y + 3 + bm.getHeight() + sm.getAscent());
    }

    private void drawLine(Graphics2D g, List<AutotuneSession.Point> pts, double tStart, int left, int right, int top, int bottom,
                          double lo, double hi, boolean target, Color colour, float width) {
        Path2D path = new Path2D.Double();
        boolean started = false;
        for (AutotuneSession.Point p : pts) {
            double v = target ? p.target : p.lambda;
            if (!Double.isFinite(v)) {
                started = false;
                continue;
            }
            int xx = x(p.time, tStart, left, right), yy = y(v, lo, hi, top, bottom);
            if (started) {
                path.lineTo(xx, yy);
            } else {
                path.moveTo(xx, yy);
                started = true;
            }
        }
        g.setColor(colour);
        g.setStroke(new BasicStroke(width));
        g.draw(path);
    }

    private static int x(double t, double tStart, int left, int right) {
        return left + (int) Math.round((t - tStart) / AutotuneSession.CHART_SECONDS * (right - left));
    }

    private static int y(double v, double lo, double hi, int top, int bottom) {
        return bottom - (int) Math.round((v - lo) / (hi - lo) * (bottom - top));
    }

    /** Condition lights: one small label per filter reason, grey while inactive. */
    /**
     * What stops learning right now, and only that: the reason holding learning back (with the names of the
     * blocking formulas for the filter list, and "hold-off" while one runs), large and tinted in its colour,
     * then any other conditions that are also active, smaller. While learning: one green line.
     */
    public static final class Lights extends JPanel {
        private final JLabel main = new JLabel();
        private final JLabel also = new JLabel();
        private final JPanel strip = new JPanel(new BorderLayout());
        private Color tint;
        private String key = "";

        public Lights() {
            super(new BorderLayout(0, 2));
            setOpaque(false);
            main.setFont(main.getFont().deriveFont(Font.BOLD, 14f));
            main.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 6));
            also.setFont(also.getFont().deriveFont(11f));
            also.setForeground(AutotunePalette.muted());
            also.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 4));
            strip.setOpaque(false);
            strip.add(main);
            add(strip, BorderLayout.NORTH);
            add(also, BorderLayout.CENTER);
            update(null, java.util.Collections.emptySet(), java.util.Collections.emptyList(), false);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            super.paintComponent(g0);
            if (tint == null) {
                return;
            }
            // a translucent band in the reason's colour behind the main line, with a solid edge on the left
            Graphics2D g = (Graphics2D) g0.create();
            Rectangle r = strip.getBounds();
            g.setColor(new Color(tint.getRed(), tint.getGreen(), tint.getBlue(), 60)); // [tag:fixed_color] translucent reason colour
            g.fillRect(r.x, r.y, r.width, r.height);
            g.setColor(tint);
            g.fillRect(r.x, r.y, 4, r.height);
            g.dispose();
        }

        /**
         * @param reason   why the last sample was not learned from (null: it was, or nothing ran yet)
         * @param active   conditions true in the latest sample
         * @param filters  names of the filter-list formulas that block (or hold off)
         * @param running  whether the autotuner is learning at all
         */
        public void update(ExclusionFilter.Reason reason, Set<ExclusionFilter.Reason> active, List<String> filters, boolean running) {
            String text;
            Color colour;
            List<String> others = new ArrayList<>();
            if (!running) {
                text = "Not running";
                colour = null;
            } else if (reason == null) {
                text = "● Learning";
                colour = new Color(0x2e7d32); // [tag:fixed_color] status/data colour with the same meaning in every theme
            } else {
                text = "■ " + label(reason, filters) + (active.contains(reason) ? "" : " · hold-off");
                colour = reason.colour;
            }
            if (running) {
                for (ExclusionFilter.Reason r : active) {
                    if (r != reason && r != ExclusionFilter.Reason.PAUSED) {
                        others.add(label(r, filters));
                    }
                }
            }
            String alsoText = others.isEmpty() ? "" : "also: " + String.join(", ", others);
            String k = text + "|" + alsoText;
            if (!k.equals(key)) {
                key = k;
                main.setText(text);
                main.setToolTipText(text);
                also.setText(alsoText);
                also.setVisible(!others.isEmpty());
                tint = colour;
                main.setForeground(colour == null ? AutotunePalette.muted() : null);
                revalidate();
                repaint();
            }
        }

        private static String label(ExclusionFilter.Reason r, List<String> filters) {
            return r == ExclusionFilter.Reason.FILTER && !filters.isEmpty() ? "Filter: " + String.join(", ", filters) : r.label;
        }

        String mainTextForTests() {
            return main.getText();
        }

        String alsoTextForTests() {
            return also.getText();
        }
    }
}
