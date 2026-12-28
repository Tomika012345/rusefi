package com.rusefi.redesign;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/** The design's VALUES list: name (link blue), live value and unit for a set of gauges. */
final class ValuesList extends JComponent {
    private static final int ROW = 18;
    private static final int HEADER = 20;

    private final LiveData data;
    private final List<GaugeSpec> rows = new ArrayList<>();

    ValuesList(LiveData data) {
        this.data = data;
        setOpaque(true);
        setBackground(Rd.BG);
        data.addListener(this::repaint);
    }

    void setRows(List<GaugeSpec> specs) {
        rows.clear();
        rows.addAll(specs);
        for (GaugeSpec s : specs) {
            data.want(s.channel);
        }
        revalidate();
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(300, HEADER + rows.size() * ROW + 6);
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        Rd.text(g);
        int w = getWidth();
        g.setColor(Rd.BG);
        g.fillRect(0, 0, w, getHeight());
        int valueX = w - 122, unitX = w - 50;
        g.setFont(Rd.mono(Rd.TEXT - 1));
        FontMetrics fm = g.getFontMetrics();
        g.setColor(Rd.DIM);
        int y = fm.getAscent() + 3;
        g.drawString("Name", 8, y);
        g.drawString("Value", valueX, y);
        g.drawString("Unit", unitX, y);
        g.setFont(Rd.mono(Rd.TEXT - 1));
        fm = g.getFontMetrics();
        for (int i = 0; i < rows.size(); i++) {
            GaugeSpec s = rows.get(i);
            int base = HEADER + i * ROW + fm.getAscent();
            g.setColor(Rd.FG);
            g.drawString(Rd.fit(s.shortTitle, fm, valueX - 16), 8, base);
            double v = data.value(s.channel);
            int zone = s.zone(v);
            String text = Rd.format(v, s.decimals) + (zone == 2 ? " !!" : zone == 1 ? " !" : "");
            if (zone == 2) {
                g.setColor(Rd.FG);
                g.fillRect(valueX - 2, base - fm.getAscent(), fm.stringWidth(text) + 4, fm.getHeight());
                g.setColor(Rd.BG);
            } else {
                g.setColor(Rd.BRIGHT);
            }
            g.drawString(text, valueX, base);
            g.setColor(Rd.DIM);
            g.drawString(Rd.fit(s.units, fm, w - unitX - 4), unitX, base);
        }
        g.dispose();
    }
}
