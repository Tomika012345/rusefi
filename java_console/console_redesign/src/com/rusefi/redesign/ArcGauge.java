package com.rusefi.redesign;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Arc2D;

/**
 * A plain gauge card: name and units on top, a thin 240° arc filled from the minimum to the value, the
 * value in the middle, and the scale's ends under the arc. The arc and value turn amber in a warning
 * zone and red in danger; nothing else on the card changes.
 */
final class ArcGauge extends JComponent {
    private static final double START = 210;
    private static final double SWEEP = 240;

    private final GaugeSpec spec;
    private double value = Double.NaN;

    ArcGauge(GaugeSpec spec) {
        this.spec = spec;
        setOpaque(true);
        setPreferredSize(new Dimension(150, 132));
        setMinimumSize(new Dimension(110, 110));
    }

    GaugeSpec spec() {
        return spec;
    }

    void setValue(double value) {
        if (Double.compare(this.value, value) != 0) {
            this.value = value;
            repaint();
        }
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        Rd.text(g);
        int w = getWidth(), h = getHeight();
        g.setColor(Rd.BG);
        g.fillRect(0, 0, w, h);
        g.setColor(Rd.PANEL);
        g.fillRoundRect(3, 3, w - 6, h - 6, 6, 6);
        g.setColor(Rd.LINE);
        g.drawRoundRect(3, 3, w - 7, h - 7, 6, 6);
        if (spec == null) {
            g.dispose();
            return;
        }
        int pad = 11;
        g.setFont(Rd.uiBold(11f));
        FontMetrics fm = g.getFontMetrics();
        int top = 8 + fm.getAscent();
        String units = spec.units.equalsIgnoreCase(spec.shortTitle) ? "" : spec.units;
        g.setColor(Rd.DIM);
        g.drawString(units, w - pad - fm.stringWidth(units), top);
        g.drawString(Rd.fit(spec.shortTitle.toUpperCase(java.util.Locale.ROOT), fm, w - 2 * pad - fm.stringWidth(units) - 6), pad, top);

        // arc
        int zone = spec.zone(value);
        Color color = Rd.zoneColor(zone, Rd.ACCENT);
        double size = Math.min(w - 2 * pad - 8, h - top - 18);
        double r = size / 2;
        double cx = w / 2.0, cy = top + 8 + r;
        float stroke = (float) Math.max(3, r * 0.10);
        g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(Rd.TRACK);
        g.draw(new Arc2D.Double(cx - r, cy - r, 2 * r, 2 * r, START, -SWEEP, Arc2D.OPEN));
        if (!Double.isNaN(value)) {
            double t = Math.max(0, Math.min(1, (value - spec.min) / (spec.max - spec.min)));
            if (t > 0.002) {
                g.setColor(color);
                g.draw(new Arc2D.Double(cx - r, cy - r, 2 * r, 2 * r, START, -SWEEP * t, Arc2D.OPEN));
            }
        }

        // value
        String text = Rd.format(value, spec.decimals);
        Font big = Rd.mono((float) Math.max(12, r * 0.46));
        g.setFont(big);
        FontMetrics bm = g.getFontMetrics();
        while (bm.stringWidth(text) > r * 1.6 && big.getSize2D() > 10) {
            big = big.deriveFont(big.getSize2D() - 1);
            g.setFont(big);
            bm = g.getFontMetrics();
        }
        g.setColor(zone == 0 ? Rd.BRIGHT : color);
        g.drawString(text, (float) (cx - bm.stringWidth(text) / 2.0), (float) (cy + bm.getAscent() * 0.35));

        // scale ends, under the arc's ends
        g.setFont(Rd.mono(10.5f));
        fm = g.getFontMetrics();
        g.setColor(Rd.DIM);
        double endY = cy + r * Math.sin(Math.toRadians(30)) + fm.getAscent() + 3;
        String lo = Rd.trim(spec.min), hi = Rd.trim(spec.max);
        double ex = r * Math.cos(Math.toRadians(30));
        g.drawString(lo, (float) (cx - ex - fm.stringWidth(lo) / 2.0), (float) endY);
        g.drawString(hi, (float) (cx + ex - fm.stringWidth(hi) / 2.0), (float) endY);
        g.dispose();
    }
}
