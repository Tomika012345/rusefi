package com.rusefi.redesign;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.*;

/** A flat icon button drawn from the design's 24-unit stroke icons. */
final class IconButton extends JButton {
    enum Glyph { UNDO, REDO, SEND, BURN, LOG, FULLSCREEN, PAUSE, PLAY }

    private Glyph glyph;
    private boolean hover;
    private Color dot = Rd.RED;

    IconButton(Glyph glyph, String tooltip) {
        this.glyph = glyph;
        setToolTipText(tooltip);
        getAccessibleContext().setAccessibleName(tooltip);
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setOpaque(false);
        setPreferredSize(new Dimension(26, 24));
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

    void setGlyph(Glyph glyph) {
        this.glyph = glyph;
        repaint();
    }

    void setDot(Color dot) {
        this.dot = dot;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        Rd.antialias(g);
        boolean enabled = isEnabled();
        if (hover && enabled) {
            g.setColor(Rd.HOVER);
            g.fill(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 6, 6));
        }
        double s = 15 / 24.0;
        g.translate((getWidth() - 15) / 2.0, (getHeight() - 15) / 2.0);
        g.scale(s, s);
        Color c = !enabled ? Rd.DISABLED : hover ? Color.WHITE : new Color(0xCFCFCF); // [tag:fixed_color] design icon grey
        g.setColor(c);
        g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D p = new Path2D.Double();
        switch (glyph) {
            case UNDO:
                p.moveTo(9, 14); p.lineTo(4, 9); p.lineTo(9, 4);
                p.moveTo(4, 9); p.lineTo(15, 9);
                p.append(new Arc2D.Double(10, 9, 10, 10, 90, -180, Arc2D.OPEN), true);
                p.lineTo(12, 19);
                break;
            case REDO:
                p.moveTo(15, 14); p.lineTo(20, 9); p.lineTo(15, 4);
                p.moveTo(20, 9); p.lineTo(9, 9);
                p.append(new Arc2D.Double(4, 9, 10, 10, 90, 180, Arc2D.OPEN), true);
                p.lineTo(12, 19);
                break;
            case SEND:
                p.moveTo(12, 20); p.lineTo(12, 8);
                p.moveTo(7, 13); p.lineTo(12, 8); p.lineTo(17, 13);
                p.moveTo(4, 4); p.lineTo(20, 4);
                break;
            case BURN:
                p.moveTo(12, 3);
                p.curveTo(15, 7, 18, 9, 18, 14);
                p.append(new Arc2D.Double(6, 8, 12, 12, 0, -180, Arc2D.OPEN), true);
                p.curveTo(6, 11, 8, 9, 9, 7);
                p.curveTo(10, 9, 12, 10, 12, 10);
                break;
            case FULLSCREEN:
                p.moveTo(4, 9); p.lineTo(4, 4); p.lineTo(9, 4);
                p.moveTo(20, 9); p.lineTo(20, 4); p.lineTo(15, 4);
                p.moveTo(4, 15); p.lineTo(4, 20); p.lineTo(9, 20);
                p.moveTo(20, 15); p.lineTo(20, 20); p.lineTo(15, 20);
                break;
            case PAUSE:
                g.fill(new Rectangle2D.Double(7, 5, 3.5, 14));
                g.fill(new Rectangle2D.Double(13.5, 5, 3.5, 14));
                break;
            case PLAY:
                Path2D tri = new Path2D.Double();
                tri.moveTo(8, 5); tri.lineTo(19, 12); tri.lineTo(8, 19); tri.closePath();
                g.fill(tri);
                break;
            case LOG:
                g.setColor(enabled ? dot : Rd.DISABLED);
                g.fill(new Ellipse2D.Double(7, 7, 10, 10));
                break;
        }
        g.draw(p);
        g.dispose();
    }
}
