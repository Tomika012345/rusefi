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
            g.drawString("Lambda chart", 8, 16);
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
        g.drawString("λ", lx, ly);
        g.setColor(AutotunePalette.muted());
        g.drawString("target", lx + 12, ly);
        lx += 52;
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
        g.dispose();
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
    public static final class Lights extends JPanel {
        private final java.util.Map<ExclusionFilter.Reason, JLabel> labels = new java.util.EnumMap<>(ExclusionFilter.Reason.class);

        public Lights() {
            super(new GridLayout(0, 2, 6, 0));
            for (ExclusionFilter.Reason r : ExclusionFilter.Reason.values()) {
                // delay steps belong to the lambda delay window, which shows its own status
                if (r == ExclusionFilter.Reason.PAUSED || r == ExclusionFilter.Reason.NO_DATA
                    || r == ExclusionFilter.Reason.DELAY_STEP) {
                    continue;
                }
                JLabel l = new JLabel("● " + r.label);
                l.setFont(l.getFont().deriveFont(10f));
                labels.put(r, l);
                add(l);
            }
        }

        public void update(Set<ExclusionFilter.Reason> active) {
            for (java.util.Map.Entry<ExclusionFilter.Reason, JLabel> e : labels.entrySet()) {
                boolean on = active.contains(e.getKey());
                e.getValue().setForeground(on ? e.getKey().colour.darker() : AutotunePalette.muted());
            }
        }
    }
}
