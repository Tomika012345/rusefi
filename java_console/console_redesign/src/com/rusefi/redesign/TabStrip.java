package com.rusefi.redesign;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Page tabs as text: "F2 Dashboard", the current page in inverse video. Function keys switch pages. */
final class TabStrip extends JPanel {
    private final List<Tab> tabs = new ArrayList<>();
    private final Consumer<String> onSelect;
    private String selected;

    TabStrip(Consumer<String> onSelect) {
        super(new FlowLayout(FlowLayout.LEFT, 0, 0));
        this.onSelect = onSelect;
        setOpaque(false);
    }

    void addTab(String name) {
        Tab tab = new Tab(name, "F" + (tabs.size() + 1));
        tabs.add(tab);
        add(tab);
    }

    void select(String name) {
        selected = name;
        for (Tab t : tabs) {
            t.repaint();
        }
    }

    String selected() {
        return selected;
    }

    private final class Tab extends JComponent {
        private final String name;
        private final String key;
        private boolean hover;

        Tab(String name, String key) {
            this.name = name;
            this.key = key;
            setFont(Rd.mono(Rd.TEXT));
            setName(name);
            setToolTipText(name + " (" + key + ")");
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    onSelect.accept(name);
                }

                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    repaint();
                }
            });
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(getFont());
            return new Dimension(fm.stringWidth(" " + key + " " + name + " ") + 2, fm.getHeight() + 6);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Rd.text(g);
            boolean current = name.equals(selected);
            int w = getWidth(), h = getHeight();
            g.setColor(current ? Rd.FG : Rd.BG);
            g.fillRect(0, 0, w, h);
            g.setFont(getFont());
            FontMetrics fm = g.getFontMetrics();
            int y = (h + fm.getAscent() - fm.getDescent()) / 2;
            int x = 1 + fm.stringWidth(" ");
            g.setColor(current ? Rd.BG : Rd.DIM);
            g.drawString(key, x, y);
            x += fm.stringWidth(key + " ");
            g.setColor(current ? Rd.BG : hover ? Rd.BRIGHT : Rd.FG);
            g.drawString(name, x, y);
            if (hover && !current) {
                g.drawLine(x, y + 2, x + fm.stringWidth(name), y + 2);
            }
            g.dispose();
        }
    }
}
