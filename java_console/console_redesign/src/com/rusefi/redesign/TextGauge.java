package com.rusefi.redesign;

import javax.swing.*;
import java.awt.*;

/**
 * A text-mode gauge: a framed box with the name and units, the value in large digits, and a bar of
 * character cells filled from the gauge's minimum to its maximum. A warning shows "!" beside the value;
 * danger turns the whole box to inverse video.
 */
final class TextGauge extends JComponent {
    private GaugeSpec spec;
    private double value = Double.NaN;

    TextGauge(GaugeSpec spec) {
        this.spec = spec;
        setOpaque(true);
        setPreferredSize(new Dimension(150, 108));
        setMinimumSize(new Dimension(110, 96));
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
        int zone = spec == null ? 0 : spec.zone(value);
        boolean danger = zone == 2;
        Color bg = danger ? Rd.FG : Rd.BG;
        Color fg = danger ? Rd.BG : Rd.FG;
        Color bright = danger ? Rd.BG : Rd.BRIGHT;
        Color dim = danger ? Rd.BG : Rd.DIM;
        g.setColor(bg);
        g.fillRect(0, 0, w, h);
        g.setColor(danger ? Rd.BG : Rd.LINE);
        g.drawRect(2, 2, w - 5, h - 5);
        if (spec == null) {
            g.dispose();
            return;
        }
        int pad = 10;
        Font small = Rd.mono(12f);
        g.setFont(small);
        FontMetrics fm = g.getFontMetrics();
        int y = 6 + fm.getAscent();
        String units = spec.units.equalsIgnoreCase(spec.shortTitle) ? "" : spec.units;
        g.setColor(dim);
        g.drawString(units, w - pad - fm.stringWidth(units), y);
        g.setColor(fg);
        g.drawString(Rd.fit(spec.shortTitle.toUpperCase(java.util.Locale.ROOT), fm, w - 2 * pad - fm.stringWidth(units) - 6), pad, y);

        // value
        String text = Rd.format(value, spec.decimals);
        Font big = Rd.monoBold(30f);
        g.setFont(big);
        FontMetrics bm = g.getFontMetrics();
        while (bm.stringWidth(text) > w - 2 * pad - 14 && big.getSize2D() > 12) {
            big = big.deriveFont(big.getSize2D() - 1);
            g.setFont(big);
            bm = g.getFontMetrics();
        }
        int vy = y + 6 + bm.getAscent() - 4;
        g.setColor(bright);
        int vx = w - pad - bm.stringWidth(text) - 14;
        g.drawString(text, vx, vy);
        if (zone == 1) {
            g.setFont(Rd.monoBold(16f));
            g.drawString("!", w - pad - 9, vy);
        }

        // bar of cells
        g.setFont(small);
        int cell = Math.max(5, fm.charWidth('0') - 1);
        int barTop = vy + 8;
        int barH = 10;
        int cells = Math.max(4, (w - 2 * pad) / cell);
        int barX = pad + (w - 2 * pad - cells * cell) / 2;
        double t = Double.isNaN(value) ? 0 : (value - spec.min) / (spec.max - spec.min);
        int filled = (int) Math.round(Math.max(0, Math.min(1, t)) * cells);
        for (int i = 0; i < cells; i++) {
            int x = barX + i * cell;
            if (i < filled) {
                g.setColor(fg);
                g.fillRect(x, barTop, cell - 1, barH);
            } else {
                g.setColor(danger ? Rd.DIM : Rd.GRID);
                g.fillRect(x, barTop, cell - 1, barH);
            }
        }
        // scale ends
        int ly = barTop + barH + fm.getAscent() + 2;
        if (ly < h - 3) {
            String lo = Rd.trim(spec.min), hi = Rd.trim(spec.max);
            g.setColor(dim);
            g.drawString(lo, barX, ly);
            g.drawString(hi, barX + cells * cell - 1 - fm.stringWidth(hi), ly);
        }
        g.dispose();
    }
}
