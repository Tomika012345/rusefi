package com.rusefi.redesign;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.*;

/**
 * A classic analog gauge in one of a few traditional styles: tick marks and numbers on a dial, warning and
 * danger bands from the INI's limits, a needle, and a small value readout.
 */
final class ClassicGauge extends JComponent {
    enum Style {
        /** Black sport dial: white ticks and numbers, orange needle, thin metal bezel. */
        SPORT,
        /** Vintage ivory dial: black ticks and numbers, red needle, dark bezel. */
        VINTAGE,
        /** Panel meter: a 90° scale in a rectangular window, needle pivoting below. */
        PANEL,
        /** Plain dark dial: grey face, fine ticks, white needle, no bezel. */
        PLAIN
    }

    // [tag:fixed_color] the dial colours below are each style's own
    private static final Color SPORT_FACE = new Color(0x0E0E0E);
    private static final Color SPORT_NEEDLE = new Color(0xFF8A1F);
    private static final Color IVORY = new Color(0xEDE6D2);
    private static final Color IVORY_SHADE = new Color(0xD8CFB6);
    private static final Color INK = new Color(0x1A1A1A);
    private static final Color VINTAGE_NEEDLE = new Color(0xC81E1E);
    private static final Color BEZEL_LIGHT = new Color(0x9A9A9A);
    private static final Color BEZEL_DARK = new Color(0x3A3A3A);
    private static final Color PLAIN_FACE = new Color(0x1A1C1F);
    private static final Color DANGER = new Color(0xD83A34);
    private static final Color WARNING = new Color(0xE3A22A);

    private final GaugeSpec spec;
    private final Style style;
    private double value = Double.NaN;

    ClassicGauge(GaugeSpec spec, Style style) {
        this.spec = spec;
        this.style = style;
        setOpaque(true);
        setPreferredSize(new Dimension(160, 176));
        setMinimumSize(new Dimension(110, 120));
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
        if (spec != null) {
            if (style == Style.PANEL) {
                paintPanel(g, w, h);
            } else {
                paintRound(g, w, h);
            }
        }
        g.dispose();
    }

    // ------------------------------------------------------------------ round dials

    private void paintRound(Graphics2D g, int w, int h) {
        double titleH = 18;
        double r = Math.min(w - 10, h - titleH - 8) / 2.0;
        double cx = w / 2.0;
        // the dial and its title sit together in the middle of the cell
        double cy = (h - (2 * r + titleH)) / 2.0 + r;
        double titleY = cy + r + 14;
        Color face, ink, needle;
        switch (style) {
            case VINTAGE:
                face = IVORY;
                ink = INK;
                needle = VINTAGE_NEEDLE;
                break;
            case PLAIN:
                face = PLAIN_FACE;
                ink = new Color(0xBFC3C8); // [tag:fixed_color]
                needle = Rd.BRIGHT;
                break;
            default:
                face = SPORT_FACE;
                ink = Rd.BRIGHT;
                needle = SPORT_NEEDLE;
        }
        // bezel
        if (style == Style.SPORT) {
            g.setPaint(new GradientPaint((float) cx, (float) (cy - r), BEZEL_LIGHT, (float) cx, (float) (cy + r), BEZEL_DARK));
            g.fill(circle(cx, cy, r));
            r -= Math.max(2, r * 0.05);
        } else if (style == Style.VINTAGE) {
            g.setColor(BEZEL_DARK);
            g.fill(circle(cx, cy, r));
            g.setColor(INK);
            g.fill(circle(cx, cy, r - 2));
            r -= Math.max(3, r * 0.07);
        }
        if (style == Style.VINTAGE) {
            g.setPaint(new RadialGradientPaint((float) cx, (float) (cy - r * 0.3), (float) (r * 1.3),
                new float[]{0f, 1f}, new Color[]{IVORY, IVORY_SHADE}));
        } else {
            g.setColor(face);
        }
        g.fill(circle(cx, cy, r));
        if (style == Style.PLAIN) {
            g.setColor(Rd.LINE);
            g.setStroke(new BasicStroke(1f));
            g.draw(circle(cx, cy, r));
        }

        double start = 225, sweep = 270;
        // zone bands
        bands(g, cx, cy, r * 0.90, r * 0.07, start, sweep);
        // scale
        scale(g, cx, cy, r, start, sweep, ink);
        // readout
        String text = Rd.format(value, spec.decimals);
        int zone = spec.zone(value);
        Font f = Rd.mono((float) Math.max(10, r * 0.19));
        g.setFont(f);
        FontMetrics fm = g.getFontMetrics();
        double ry = cy + r * 0.70;
        Color readout = zone == 2 ? DANGER : zone == 1 ? WARNING : ink;
        if (style == Style.SPORT || style == Style.PLAIN) {
            int bw = fm.stringWidth(text) + 10, bh = fm.getAscent() + 4;
            g.setColor(new Color(0x050505)); // [tag:fixed_color] readout window
            g.fill(new RoundRectangle2D.Double(cx - bw / 2.0, ry - fm.getAscent() - 1, bw, bh, 4, 4));
            g.setColor(Rd.LINE);
            g.draw(new RoundRectangle2D.Double(cx - bw / 2.0, ry - fm.getAscent() - 1, bw, bh, 4, 4));
        }
        g.setColor(readout);
        g.drawString(text, (float) (cx - fm.stringWidth(text) / 2.0), (float) ry);
        g.setFont(Rd.ui((float) Math.max(8, r * 0.13)));
        fm = g.getFontMetrics();
        g.setColor(style == Style.VINTAGE ? INK : Rd.DIM);
        String units = spec.units;
        g.drawString(units, (float) (cx - fm.stringWidth(units) / 2.0), (float) (cy - r * 0.30));
        // needle
        needle(g, cx, cy, r * 0.86, r * 0.16, start, sweep, needle, style == Style.VINTAGE ? INK : new Color(0x2A2A2A)); // [tag:fixed_color] hub
        // title
        g.setFont(Rd.uiBold(11f));
        fm = g.getFontMetrics();
        String title = Rd.fit(spec.shortTitle.toUpperCase(java.util.Locale.ROOT), fm, w - 8);
        g.setColor(Rd.FG);
        g.drawString(title, (float) (cx - fm.stringWidth(title) / 2.0), (float) titleY);
    }

    // ------------------------------------------------------------------ panel meter

    private void paintPanel(Graphics2D g, int w, int h) {
        double titleH = 18;
        double boxX = 6, boxY = 6, boxW = w - 12, boxH = h - titleH - 12;
        g.setColor(BEZEL_DARK);
        g.fill(new RoundRectangle2D.Double(boxX - 2, boxY - 2, boxW + 4, boxH + 4, 6, 6));
        g.setPaint(new GradientPaint(0, (float) boxY, IVORY, 0, (float) (boxY + boxH), IVORY_SHADE));
        g.fill(new RoundRectangle2D.Double(boxX, boxY, boxW, boxH, 4, 4));
        double start = 140, sweep = 100;
        double r = Math.min(boxH * 0.85, boxW / 1.9);
        double cx = w / 2.0, cy = boxY + boxH * 0.40 + r;
        Shape clip = g.getClip();
        g.clip(new RoundRectangle2D.Double(boxX, boxY, boxW, boxH, 4, 4));
        bands(g, cx, cy, r * 0.93, r * 0.05, start, sweep);
        panelScale(g, cx, cy, r, start, sweep);
        needle(g, cx, cy, r * 1.02, 0, start, sweep, VINTAGE_NEEDLE, INK);
        g.setClip(clip);
        // value and units in the window's lower corners
        String text = Rd.format(value, spec.decimals);
        int zone = spec.zone(value);
        g.setFont(Rd.mono(14f));
        FontMetrics fm = g.getFontMetrics();
        g.setColor(zone == 2 ? DANGER : zone == 1 ? WARNING : INK);
        g.drawString(text, (float) (boxX + boxW - 6 - fm.stringWidth(text)), (float) (boxY + boxH - 6));
        g.setFont(Rd.ui(10.5f));
        g.setColor(INK);
        g.drawString(spec.units, (float) (boxX + 6), (float) (boxY + boxH - 7));
        g.setFont(Rd.uiBold(11f));
        fm = g.getFontMetrics();
        String title = spec.shortTitle.toUpperCase(java.util.Locale.ROOT);
        g.setColor(Rd.FG);
        g.drawString(title, (float) (cx - fm.stringWidth(title) / 2.0), h - 6f);
    }

    // ------------------------------------------------------------------ shared parts

    private void bands(Graphics2D g, double cx, double cy, double r, double width, double start, double sweep) {
        g.setStroke(new BasicStroke((float) Math.max(2, width), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        int steps = 240;
        for (int i = 0; i < steps; i++) {
            double v = spec.min + (spec.max - spec.min) * (i + 0.5) / steps;
            int zone = spec.zone(v);
            if (zone == 0) {
                continue;
            }
            g.setColor(zone == 2 ? DANGER : WARNING);
            double a0 = start - sweep * i / steps;
            g.draw(new Arc2D.Double(cx - r, cy - r, 2 * r, 2 * r, a0, -sweep / steps - 0.3, Arc2D.OPEN));
        }
    }

    private void scale(Graphics2D g, double cx, double cy, double r, double start, double sweep, Color ink) {
        double divisor = spec.max >= 2000 && spec.units.toLowerCase().contains("rpm") ? 1000 : 1;
        double scaled = (spec.max - spec.min) / divisor;
        double labels = sweep > 180 ? 8 : 5;
        // long numbers (thousands, decimals) get fewer labels so they never touch
        int widest = Math.max(Rd.trim(spec.max / divisor).length(), Rd.trim(spec.min / divisor).length());
        if (widest >= 4) {
            labels = labels / 1.6;
        }
        double step = (divisor > 1 && scaled <= 12 && sweep > 180 ? 1 : Rd.niceStep(scaled / labels)) * divisor;
        double first = Math.ceil(spec.min / step - 1e-9) * step;
        g.setColor(ink);
        Font font = (style == Style.VINTAGE || style == Style.PANEL) ? Rd.uiBold((float) Math.max(8, r * 0.15))
            : Rd.ui((float) Math.max(8, r * 0.16));
        g.setFont(font);
        FontMetrics fm = g.getFontMetrics();
        int minors = 5;
        for (double v = first; v <= spec.max + step * 1e-6; v += step) {
            double a = angle(v, start, sweep);
            tick(g, cx, cy, a, r * 0.80, r * 0.97, (float) Math.max(1.5, r * 0.03));
            for (int m = 1; m < minors; m++) {
                double mv = v + step * m / minors;
                if (mv > spec.max) {
                    break;
                }
                tick(g, cx, cy, angle(mv, start, sweep), r * 0.89, r * 0.97, (float) Math.max(0.8, r * 0.012));
            }
            String label = Rd.trim(v / divisor);
            double lr = r * 0.64;
            g.drawString(label, (float) (cx + Math.cos(a) * lr - fm.stringWidth(label) / 2.0),
                (float) (cy - Math.sin(a) * lr + fm.getAscent() / 2.0 - 1));
        }
    }

    /** Panel-meter scale: ticks hanging inward from the arc, numbers above it. */
    private void panelScale(Graphics2D g, double cx, double cy, double r, double start, double sweep) {
        double divisor = spec.max >= 2000 && spec.units.toLowerCase().contains("rpm") ? 1000 : 1;
        double step = Rd.niceStep((spec.max - spec.min) / divisor / 5) * divisor;
        double first = Math.ceil(spec.min / step - 1e-9) * step;
        g.setColor(INK);
        g.setStroke(new BasicStroke(1f));
        g.draw(new Arc2D.Double(cx - r, cy - r, 2 * r, 2 * r, start, -sweep, Arc2D.OPEN));
        g.setFont(Rd.uiBold((float) Math.max(9, r * 0.11)));
        FontMetrics fm = g.getFontMetrics();
        for (double v = first; v <= spec.max + step * 1e-6; v += step) {
            double a = angle(v, start, sweep);
            tick(g, cx, cy, a, r * 0.90, r, (float) Math.max(1.5, r * 0.018));
            for (int m = 1; m < 5; m++) {
                double mv = v + step * m / 5;
                if (mv > spec.max) {
                    break;
                }
                tick(g, cx, cy, angle(mv, start, sweep), r * (m == 2.5 ? 0.92 : 0.95), r, 1f);
            }
            String label = Rd.trim(v / divisor);
            double lr = r * 1.09;
            g.drawString(label, (float) (cx + Math.cos(a) * lr - fm.stringWidth(label) / 2.0),
                (float) (cy - Math.sin(a) * lr + fm.getAscent() / 2.0 - 1));
        }
    }

    private void needle(Graphics2D g, double cx, double cy, double length, double hub, double start, double sweep,
                        Color color, Color hubColor) {
        if (!Double.isNaN(value)) {
            double a = angle(Math.max(spec.min, Math.min(spec.max, value)), start, sweep);
            double tail = length * 0.18;
            double half = Math.max(1.2, length * 0.025);
            double dx = Math.cos(a), dy = -Math.sin(a);
            Path2D p = new Path2D.Double();
            p.moveTo(cx + dx * length, cy + dy * length);
            p.lineTo(cx - dy * half - dx * tail, cy + dx * half - dy * tail);
            p.lineTo(cx + dy * half - dx * tail, cy - dx * half - dy * tail);
            p.closePath();
            g.setColor(color);
            g.fill(p);
        }
        if (hub > 0) {
            g.setColor(hubColor);
            g.fill(circle(cx, cy, hub * 0.6));
            g.setColor(new Color(0x555555)); // [tag:fixed_color] hub rim
            g.setStroke(new BasicStroke(1f));
            g.draw(circle(cx, cy, hub * 0.6));
        }
    }

    private double angle(double v, double start, double sweep) {
        double t = (v - spec.min) / (spec.max - spec.min);
        return Math.toRadians(start - sweep * t);
    }

    private static void tick(Graphics2D g, double cx, double cy, double a, double r0, double r1, float width) {
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        g.draw(new Line2D.Double(cx + Math.cos(a) * r0, cy - Math.sin(a) * r0, cx + Math.cos(a) * r1, cy - Math.sin(a) * r1));
    }

    private static Ellipse2D circle(double cx, double cy, double r) {
        return new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r);
    }
}
