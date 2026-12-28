package com.rusefi.redesign;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/** A flat text button: no frame until the mouse is over it, dim when disabled. */
final class FlatButton extends JButton {
    private boolean hover;

    FlatButton(String text, String tooltip) {
        super(text);
        setToolTipText(tooltip);
        setFont(Rd.ui(Rd.TEXT - 0.5f));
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

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(getFont());
        return new Dimension(fm.stringWidth(getText()) + 18, fm.getHeight() + 6);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        Rd.text(g);
        boolean active = hover && isEnabled();
        if (active) {
            g.setColor(Rd.HOVER);
            g.fillRoundRect(0, 0, getWidth(), getHeight(), 6, 6);
            g.setColor(Rd.LINE);
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 6, 6);
        }
        g.setFont(getFont());
        FontMetrics fm = g.getFontMetrics();
        g.setColor(!isEnabled() ? Rd.DISABLED : active ? Rd.BRIGHT : Rd.FG);
        String s = getText();
        g.drawString(s, (getWidth() - fm.stringWidth(s)) / 2, (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
        g.dispose();
    }
}
