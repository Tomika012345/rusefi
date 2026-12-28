package com.rusefi.redesign;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/** A text-mode button: "[Burn]", inverse video while the mouse is over it, dim when disabled. */
final class TextButton extends JButton {
    private boolean hover;

    TextButton(String text, String tooltip) {
        super(text);
        setToolTipText(tooltip);
        setFont(Rd.mono(Rd.TEXT));
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        addMouseListener(new MouseAdapter() {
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

    private String shown() {
        return "[" + getText() + "]";
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(getFont());
        return new Dimension(fm.stringWidth(shown()) + 6, fm.getHeight() + 4);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        Rd.text(g);
        g.setFont(getFont());
        FontMetrics fm = g.getFontMetrics();
        boolean active = hover && isEnabled();
        if (active) {
            g.setColor(Rd.FG);
            g.fillRect(0, 0, getWidth(), getHeight());
        }
        g.setColor(!isEnabled() ? Rd.LINE : active ? Rd.BG : Rd.FG);
        String s = shown();
        g.drawString(s, (getWidth() - fm.stringWidth(s)) / 2, (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
        g.dispose();
    }
}
