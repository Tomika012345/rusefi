package com.rusefi.redesign;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;

/** Stacked live traces over the last {@link LiveData#HISTORY_SECONDS} seconds, one strip per channel. */
final class GraphLog extends JComponent {
    private static final int AXIS_LEFT = 52;
    private static final int AXIS_BOTTOM = 18;

    static final class Trace {
        final String channel;
        final String label;
        final Color color;
                final double min;
        final double max;
        final int decimals;

        Trace(String channel, String label, Color color, double min, double max, int decimals) {
            this.channel = channel;
            this.label = label;
            this.color = color;
            this.min = min;
            this.max = max > min ? max : min + 1;
            this.decimals = decimals;
        }
    }

    private final LiveData data;
    private final List<Trace> traces = new ArrayList<>();

    GraphLog(LiveData data) {
        this.data = data;
        setOpaque(true);
        setBackground(Rd.BG);
        data.addListener(this::repaint);
    }

    void setTraces(List<Trace> list) {
        traces.clear();
        traces.addAll(list);
        for (Trace t : list) {
            data.want(t.channel);
        }
        repaint();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        Rd.text(g);
        int w = getWidth(), h = getHeight();
        g.setColor(Rd.BG);
        g.fillRect(0, 0, w, h);
        if (traces.isEmpty()) {
            g.dispose();
            return;
        }
        int plotW = w - AXIS_LEFT - 2;
        int stripH = (h - AXIS_BOTTOM) / traces.size();
        Font axis = Rd.mono(10.5f);
        for (int i = 0; i < traces.size(); i++) {
            Trace t = traces.get(i);
            int top = i * stripH;
            int bottom = top + stripH;
            g.setColor(Rd.LINE);
            g.drawLine(0, bottom, w, bottom);
            // grid at max / mid / min
            g.setFont(axis);
            FontMetrics fm = g.getFontMetrics();
            double[] levels = {t.max, (t.max + t.min) / 2, t.min};
            int padTop = 12, padBottom = 12;
            for (int k = 0; k < levels.length; k++) {
                int y = (int) Math.round(yOf(levels[k], t, top + padTop, bottom - padBottom));
                g.setColor(Rd.GRID);
                g.drawLine(AXIS_LEFT, y, w, y);
                String s = Rd.trim(levels[k]);
                g.setColor(Rd.DIM);
                int ty = k == 0 ? y + fm.getAscent() - 2 : k == 2 ? y - 2 : y + fm.getAscent() / 2 - 1;
                g.drawString(s, AXIS_LEFT - 8 - fm.stringWidth(s), ty);
            }
            // trace
            double[] samples = data.history(t.channel);
            Path2D path = new Path2D.Double();
            boolean pen = false;
            for (int s = 0; s < samples.length; s++) {
                double v = samples[s];
                if (Double.isNaN(v)) {
                    pen = false;
                    continue;
                }
                double x = AXIS_LEFT + plotW * s / (double) (samples.length - 1);
                double y = yOf(Math.max(t.min, Math.min(t.max, v)), t, top + padTop, bottom - padBottom);
                if (pen) {
                    path.lineTo(x, y);
                } else {
                    path.moveTo(x, y);
                    pen = true;
                }
            }
            Shape clip = g.getClip();
            g.clipRect(AXIS_LEFT, top + 1, w - AXIS_LEFT, stripH - 1);
            g.setColor(t.color);
            g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(path);
            g.setStroke(new BasicStroke(1f));
            g.setClip(clip);
            // chip: label and value
            Font chipFont = Rd.ui(Rd.TEXT - 1);
            g.setFont(chipFont);
            fm = g.getFontMetrics();
            String value = Rd.format(data.value(t.channel), t.decimals);
            int chipX = AXIS_LEFT + 10, chipY = top + 6;
            int chipW = fm.stringWidth(t.label) + 18 + fm.stringWidth(value) + 10;
            int chipH = fm.getHeight() + 2;
            g.setColor(Rd.PANEL);
            g.fillRoundRect(chipX, chipY, chipW, chipH, 6, 6);
            g.setColor(Rd.LINE);
            g.drawRoundRect(chipX, chipY, chipW, chipH, 6, 6);
            int baseline = chipY + 1 + fm.getAscent();
            g.setColor(t.color);
            g.drawString(t.label, chipX + 8, baseline);
            g.setColor(Rd.BRIGHT);
            g.drawString(value, chipX + 8 + fm.stringWidth(t.label) + 10, baseline);
        }
        // time axis
        g.setFont(axis);
        FontMetrics fm = g.getFontMetrics();
        g.setColor(Rd.DIM);
        int baseY = h - 5;
        int seconds = LiveData.HISTORY_SECONDS;
        for (int s = seconds; s >= 0; s -= 5) {
            String text = s == 0 ? "now" : "-" + s + " s";
            double x = AXIS_LEFT + plotW * (seconds - s) / (double) seconds;
            int tx = s == seconds ? (int) x + 2 : s == 0 ? (int) x - fm.stringWidth(text) - 4 : (int) x - fm.stringWidth(text) / 2;
            g.drawString(text, tx, baseY);
        }
        g.dispose();
    }

    private static double yOf(double v, Trace t, int top, int bottom) {
        return bottom - (v - t.min) / (t.max - t.min) * (bottom - top);
    }
}
