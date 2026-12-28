package com.rusefi.redesign;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The design's page tabs: boxed, bold, with a blue bar under the current page. */
final class TabStrip extends JPanel {
    private final List<Tab> tabs = new ArrayList<>();
    private final Consumer<String> onSelect;
    private String selected;

    TabStrip(Consumer<String> onSelect) {
        super(new FlowLayout(FlowLayout.LEFT, 6, 0));
        this.onSelect = onSelect;
        setOpaque(false);
    }

    void addTab(String name) {
        Tab tab = new Tab(name);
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
        private boolean hover;

        Tab(String name) {
            this.name = name;
            setFont(Rd.uiBold(12.5f));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setName(name);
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
            return new Dimension(fm.stringWidth(name) + 32, 30);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Rd.antialias(g);
            boolean current = name.equals(selected);
            int w = getWidth(), h = getHeight();
            g.setColor(hover && !current ? Rd.HOVER : Rd.BG);
            g.fillRect(0, 0, w, h);
            g.setColor(Rd.LINE);
            g.drawRect(0, 0, w - 1, h - 1);
            if (current) {
                g.setColor(Rd.ACCENT);
                g.fillRect(0, h - 3, w, 3);
            }
            g.setFont(getFont());
            FontMetrics fm = g.getFontMetrics();
            g.setColor(current || hover ? Color.WHITE : Rd.TEXT_2);
            g.drawString(name, (w - fm.stringWidth(name)) / 2, (h - 3 + fm.getAscent() - fm.getDescent()) / 2 + 1);
            g.dispose();
        }
    }
}
