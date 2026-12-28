package com.rusefi.redesign;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.*;

/**
 * The design's round gauge: dark bezel, red scale arc over 270°, red scale numbers, a red needle and a
 * raised hub carrying the value and units; the gauge title runs under the hub.
 */
final class RoundGauge extends JComponent {
    private static final double START_DEG = 225;
    private static final double SWEEP_DEG = 270;

    private GaugeSpec spec;
    private double value = Double.NaN;

    RoundGauge(GaugeSpec spec) {
        this.spec = spec;
        setOpaque(false);
        setPreferredSize(new Dimension(150, 150));
        setMinimumSize(new Dimension(90, 90));
    }

    void setSpec(GaugeSpec spec) {
        this.spec = spec;
        repaint();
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
        Rd.antialias(g);
        int w = getWidth(), h = getHeight();
        double d = Math.min(w, h) - 6;
        double r = d / 2;
        double cx = w / 2.0, cy = h / 2.0;

        // bezel and face
        g.setColor(Rd.GAUGE_BEZEL);
        g.fill(new Ellipse2D.Double(cx - r, cy - r, d, d));
        double fr = r * 0.90;
        g.setColor(Rd.GAUGE_FACE);
        g.fill(new Ellipse2D.Double(cx - fr, cy - fr, fr * 2, fr * 2));
        g.setColor(new Color(0x2E3238)); // [tag:fixed_color] face rim
        g.setStroke(new BasicStroke((float) Math.max(1, r * 0.012)));
        g.draw(new Ellipse2D.Double(cx - fr, cy - fr, fr * 2, fr * 2));

        if (spec == null) {
            g.dispose();
            return;
        }

        // scale arc
        double ar = r * 0.80;
        float arcWidth = (float) Math.max(2, r * 0.05);
        g.setStroke(new BasicStroke(arcWidth, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
        g.setColor(Rd.RED_BRIGHT);
        g.draw(new Arc2D.Double(cx - ar, cy - ar, ar * 2, ar * 2, START_DEG, -SWEEP_DEG, Arc2D.OPEN));

        // ticks and numbers
        double divisor = labelDivisor();
        double labels = Math.max(5, Math.min(11, r / 8));
        double scaled = (spec.max - spec.min) / divisor;
        // engine speed in thousands reads one label per thousand while it fits, as the design's 0–8
        double step = (divisor > 1 && scaled <= 12 ? 1 : niceStep(scaled / labels)) * divisor;
        double first = Math.ceil(spec.min / step - 1e-9) * step;
        Font numbers = Rd.ui((float) Math.max(8, r * 0.15));
        g.setFont(numbers);
        FontMetrics fm = g.getFontMetrics();
        for (double v = first; v <= spec.max + step * 1e-6; v += step) {
            double a = angleOf(v);
            line(g, cx, cy, a, ar + arcWidth / 2.0, ar + arcWidth / 2.0 + r * 0.07, Rd.GAUGE_TICK, (float) Math.max(1, r * 0.022));
            String text = trim(v / divisor);
            double lr = ar - r * 0.20;
            double tx = cx + Math.cos(a) * lr - fm.stringWidth(text) / 2.0;
            double ty = cy - Math.sin(a) * lr + fm.getAscent() / 2.0 - 1;
            g.setColor(Rd.RED_BRIGHT);
            g.drawString(text, (float) tx, (float) ty);
            double mid = v + step / 2;
            if (mid < spec.max) {
                line(g, cx, cy, angleOf(mid), ar + arcWidth / 2.0, ar + arcWidth / 2.0 + r * 0.04, Rd.GAUGE_TICK, (float) Math.max(1, r * 0.015));
            }
        }

        // needle
        if (!Double.isNaN(value)) {
            double a = angleOf(Math.max(spec.min, Math.min(spec.max, value)));
            line(g, cx, cy, a, r * 0.36, ar + arcWidth / 2.0, Rd.RED_BRIGHT, (float) Math.max(2, r * 0.04));
        }

        // hub
        double hr = r * 0.42;
        g.setPaint(new GradientPaint((float) cx, (float) (cy - hr), Rd.GAUGE_HUB_TOP, (float) cx, (float) (cy + hr), Rd.GAUGE_HUB_BOTTOM));
        g.fill(new Ellipse2D.Double(cx - hr, cy - hr, hr * 2, hr * 2));
        g.setColor(new Color(0x3A3F46)); // [tag:fixed_color] hub rim
        g.setStroke(new BasicStroke((float) Math.max(1, r * 0.012)));
        g.draw(new Ellipse2D.Double(cx - hr, cy - hr, hr * 2, hr * 2));

        String valueText = Rd.format(value, spec.decimals);
        Font big = Rd.ui((float) Math.max(10, r * 0.30));
        g.setFont(big);
        fm = g.getFontMetrics();
        while (fm.stringWidth(valueText) > hr * 1.8 && big.getSize2D() > 8) {
            big = big.deriveFont(big.getSize2D() - 1);
            g.setFont(big);
            fm = g.getFontMetrics();
        }
        int zone = spec.zone(value);
        g.setColor(zone == 2 ? Rd.RED_BRIGHT : zone == 1 ? Rd.AMBER : Color.WHITE);
        g.drawString(valueText, (float) (cx - fm.stringWidth(valueText) / 2.0), (float) (cy + fm.getAscent() * 0.30));

        g.setFont(Rd.uiBold((float) Math.max(7, r * 0.11)));
        fm = g.getFontMetrics();
        String units = spec.units;
        g.setColor(Rd.TEXT_2);
        g.drawString(units, (float) (cx - fm.stringWidth(units) / 2.0), (float) (cy + hr * 0.62));

        g.setFont(Rd.ui((float) Math.max(7, r * 0.12)));
        fm = g.getFontMetrics();
        String title = fit(spec.title, fm, r * 1.55);
        g.setColor(Rd.TEXT_2);
        g.drawString(title, (float) (cx - fm.stringWidth(title) / 2.0), (float) (cy + r * 0.74));
        g.dispose();
    }

    /** Engine speed reads in thousands, as the design's 0–8 scale. */
    private double labelDivisor() {
        return spec.max >= 2000 && spec.units.toLowerCase().contains("rpm") ? 1000 : 1;
    }

    private double angleOf(double v) {
        double t = (v - spec.min) / (spec.max - spec.min);
        return Math.toRadians(START_DEG - SWEEP_DEG * t);
    }

    private static void line(Graphics2D g, double cx, double cy, double a, double r0, double r1, Color c, float width) {
        g.setColor(c);
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Double(cx + Math.cos(a) * r0, cy - Math.sin(a) * r0, cx + Math.cos(a) * r1, cy - Math.sin(a) * r1));
    }

    static double niceStep(double raw) {
        if (raw <= 0 || Double.isNaN(raw)) {
            return 1;
        }
        double p = Math.pow(10, Math.floor(Math.log10(raw)));
        double f = raw / p;
        double nice = f <= 1 ? 1 : f <= 2 ? 2 : f <= 2.5 ? 2.5 : f <= 5 ? 5 : 10;
        return nice * p;
    }

    static String trim(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-6) {
            return String.valueOf((long) Math.rint(v));
        }
        String s = String.format(java.util.Locale.ROOT, "%.2f", v);
        return s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    static String fit(String text, FontMetrics fm, double width) {
        if (text == null) {
            return "";
        }
        if (fm.stringWidth(text) <= width) {
            return text;
        }
        String t = text;
        while (t.length() > 1 && fm.stringWidth(t + "…") > width) {
            t = t.substring(0, t.length() - 1);
        }
        return t + "…";
    }
}
