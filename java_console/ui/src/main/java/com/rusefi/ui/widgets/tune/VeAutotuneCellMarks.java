package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.widgets.tune.autotune.AutotuneSession;
import com.rusefi.ui.widgets.tune.autotune.VeGridView;
import com.rusefi.ui.widgets.tune.autotune.VeLearner;

import javax.swing.*;
import javax.swing.border.Border;
import java.awt.*;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * [tag:ve_autotune_page] What the autotuner knows about each cell, drawn on Tuning's own table editor:
 * tuning-status colours (or the editor's usual value colours), a tune-count pie on the left (empty ring, amber
 * share of the samples needed, green when tuned; a padlock instead on locked cells), a change bar on the
 * right (up = VE raised, down = lowered since the session start, square-root scale, full height = the
 * cell's change limit, red cap at it), both only where they fit beside the value, frames on locked and drifting cells, a stroke through
 * cells outside the allowed area, previews in italics, and a tooltip with the cell's statistics.
 */
final class VeAutotuneCellMarks implements TuningTableView.CellDecorator {
    private static final Color LOCK = new Color(0x3f6fb5); // [tag:fixed_color] status/data colour with the same meaning in every theme
    private static final Color DRIFT = new Color(0xef6c00); // [tag:fixed_color] status/data colour with the same meaning in every theme
    private static final Color PREVIEW = new Color(0x5e35b1); // [tag:fixed_color] status/data colour with the same meaning in every theme
    private static final Color TUNED = new Color(0x1d9e75); // [tag:fixed_color] status/data colour with the same meaning in every theme
    private static final Color LEARNING = new Color(0xef9f27); // [tag:fixed_color] status/data colour with the same meaning in every theme
    private static final Color RAISED = new Color(0x1d9e75); // [tag:fixed_color] status/data colour with the same meaning in every theme
    private static final Color LOWERED = new Color(0xd85a30); // [tag:fixed_color] status/data colour with the same meaning in every theme
    private static final Color LIMIT = new Color(0xc62828); // [tag:fixed_color] status/data colour with the same meaning in every theme
    private static final Color OUTSIDE = new Color(0, 0, 0, 70); // [tag:fixed_color] status/data colour with the same meaning in every theme
    private static final Color LEARNING_LOW = new Color(0xfff3d6); // [tag:fixed_color] status/data colour with the same meaning in every theme
    private static final Color LEARNING_HIGH = new Color(0xffc861); // [tag:fixed_color] status/data colour with the same meaning in every theme

    private AutotuneSession session;
    private boolean statusColours = true;
    private final Map<Long, Double> preview = new HashMap<>();
    private double[][] plusMinus;

    void setSession(AutotuneSession session) {
        this.session = session;
        preview.clear();
        plusMinus = null;
    }

    /** True: cells show their tuning status; false: the editor's usual colours by value. */
    void setStatusColours(boolean statusColours) {
        this.statusColours = statusColours;
    }

    void setPreview(Map<int[], Double> values, double[][] plusMinus) {
        preview.clear();
        if (values != null) {
            for (Map.Entry<int[], Double> e : values.entrySet()) {
                preview.put(key(e.getKey()[0], e.getKey()[1]), e.getValue());
            }
        }
        this.plusMinus = plusMinus;
    }

    private static long key(int r, int c) {
        return ((long) r << 32) | (c & 0xffffffffL);
    }

    @Override
    public void decorate(JLabel cell, int r, int c, boolean selected) {
        AutotuneSession s = session;
        if (s == null) {
            return;
        }
        VeLearner l = s.learner();
        if (r < 0 || c < 0 || r >= l.rows || c >= l.cols) {
            return;
        }
        VeLearner.Status status = l.status(r, c);
        if (statusColours) {
            Color fill = VeGridView.statusColour(status);
            if (status == VeLearner.Status.LEARNING) {
                // shaded by progress: pale to stronger amber
                fill = VeGridView.mix(LEARNING_LOW, LEARNING_HIGH, (float) l.confidence(r, c));
            }
            Color table = UIManager.getColor("Table.background");
            if (table != null && luminance(table) < 0.5) {
                // dark theme: the status colour as a tint of the dark cell, not a bright pastel
                fill = VeGridView.mix(table, fill, 0.38f);
            }
            Color background = selected ? CalibrationColorPalette.selected(fill) : fill;
            cell.setBackground(background);
            cell.setForeground(CalibrationColorPalette.foreground(background));
        }
        Double p = preview.get(key(r, c));
        if (p != null) {
            cell.setText(String.format(Locale.ROOT, "%." + decimals(cell.getText()) + "f", p));
            cell.setFont(cell.getFont().deriveFont(Font.ITALIC | Font.BOLD));
            if (!selected) {
                cell.setForeground(PREVIEW);
            }
        }
        boolean locked = status == VeLearner.Status.LOCKED || status == VeLearner.Status.AUTO_LOCKED;
        boolean drifting = status == VeLearner.Status.DRIFTING;
        boolean outside = !l.isAllowed(r, c);
        // tune count: no data / estimated = empty ring, tuned = full, else the share of samples collected
        double tuneShare = status == VeLearner.Status.NO_DATA || status == VeLearner.Status.ESTIMATED ? 0
            : status == VeLearner.Status.TUNED ? 1 : Math.min(0.99, l.confidence(r, c));
        // change since the session start, against the cell's own limit (full bar = at the limit)
        double limit = l.totalLimitPercent(r, c);
        double change = l.original(r, c) > 0 ? (l.value(r, c) / l.original(r, c) - 1) * 100 : 0;
        Border marks = new Marks(locked, drifting, outside,
            tuneShare, limit > 0 ? change / limit : 0, limit > 0 && Math.abs(change) >= limit - 0.05);
        Border current = cell.getBorder();
        cell.setBorder(current == null ? marks : BorderFactory.createCompoundBorder(current, marks));
        cell.setToolTipText(withEarlier(VeGridView.cellTooltip(s, r, c, p, plusMinus), cell.getToolTipText()));
    }

    /** The autotuner's lines first, then what the editor already shows (an unburned value). */
    private static String withEarlier(String autotune, String earlier) {
        if (earlier == null || earlier.isEmpty()) {
            return autotune;
        }
        return "<html>" + inner(autotune) + "<br><br>" + inner(earlier) + "</html>";
    }

    private static String inner(String html) {
        return html.replaceFirst("(?i)^<html>", "").replaceFirst("(?i)</html>$", "");
    }

    private static double luminance(Color c) {
        return (0.299 * c.getRed() + 0.587 * c.getGreen() + 0.114 * c.getBlue()) / 255;
    }

    private static int decimals(String text) {
        int dot = text == null ? -1 : text.indexOf('.');
        return dot < 0 ? 0 : Math.min(4, text.length() - dot - 1);
    }

    /**
     * Frames and glyphs over the cell; no insets, so the value stays where the editor centred it. In a cell
     * wide enough: the tune-count pie on the left (a padlock instead on locked cells) and the change bar on
     * the right; narrower cells keep only the frames and a corner tab for locks.
     */
    private static final class Marks implements Border {
        /** Free width each side of the value that the pie and the bar need. */
        static final int GLYPH_MIN_ROOM = 12;
        private final boolean locked;
        private final boolean drifting;
        private final boolean outside;
        private final double tuneShare;
        private final double changeShare;
        private final boolean atLimit;

        Marks(boolean locked, boolean drifting, boolean outside, double tuneShare, double changeShare,
              boolean atLimit) {
            this.locked = locked;
            this.drifting = drifting;
            this.outside = outside;
            this.tuneShare = tuneShare;
            this.changeShare = Math.max(-1, Math.min(1, changeShare));
            this.atLimit = atLimit;
        }

        @Override
        public void paintBorder(Component c, Graphics g0, int x, int y, int w, int h) {
            Graphics2D g = (Graphics2D) g0.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                // only where both glyphs fit beside the value without touching it
                int room = roomBesideText(c, w);
                boolean glyphs = room >= GLYPH_MIN_ROOM && h >= 14;
                if (outside) {
                    g.setColor(OUTSIDE);
                    g.setStroke(new BasicStroke(1f));
                    g.drawLine(x, y + h - 1, x + w - 1, y);
                }
                if (drifting) {
                    g.setColor(DRIFT);
                    g.setStroke(new BasicStroke(2f));
                    g.drawRect(x + 1, y + 1, w - 3, h - 3);
                }
                if (locked) {
                    g.setColor(LOCK);
                    g.setStroke(new BasicStroke(1.5f));
                    g.drawRect(x + 1, y + 1, w - 3, h - 3);
                }
                if (glyphs) {
                    int cy = y + h / 2;
                    int d = Math.min(10, room - 5);
                    if (locked) {
                        g.setColor(LOCK);
                        paintPadlock(g, x + 3, cy - 5);
                    } else {
                        paintPie(g, x + 3, cy - d / 2, d, c);
                    }
                    paintBar(g, x + w - 8, y + 3, h - 6, c);
                } else if (locked) {
                    g.setColor(LOCK);
                    // a narrow cell: a corner tab instead, so the glyph never covers the value
                    g.fillPolygon(new int[]{x + 1, x + 7, x + 1}, new int[]{y + 1, y + 1, y + 7}, 3);
                }
            } finally {
                g.dispose();
            }
        }

        /** Tune count: an empty ring, an amber slice growing clockwise from the top, or a full green disc. */
        private void paintPie(Graphics2D g, int x, int y, int d, Component c) {
            if (tuneShare >= 1) {
                g.setColor(TUNED);
                g.fillOval(x, y, d, d);
                return;
            }
            if (tuneShare > 0) {
                g.setColor(LEARNING);
                g.fill(new java.awt.geom.Arc2D.Double(x, y, d, d, 90, -360 * tuneShare, java.awt.geom.Arc2D.PIE));
            }
            g.setColor(muted(c));
            g.setStroke(new BasicStroke(1.1f));
            g.drawOval(x, y, d, d);
        }

        /** Change since the start: up = VE raised, down = lowered; full height = the cell's limit, capped red there. */
        private void paintBar(Graphics2D g, int x, int y, int h, Component c) {
            int mid = y + h / 2;
            g.setColor(muted(c));
            g.setStroke(new BasicStroke(1f));
            g.drawLine(x + 2, y, x + 2, y + h);
            g.drawLine(x, mid, x + 4, mid);
            // square-root scale: small changes stay visible, full height is still the limit
            int len = (int) Math.round(Math.sqrt(Math.abs(changeShare)) * h / 2.0);
            if (len == 0 && Math.abs(changeShare) > 0.01) {
                len = 1;
            }
            if (len > 0) {
                g.setColor(changeShare > 0 ? RAISED : LOWERED);
                g.fillRect(x, changeShare > 0 ? mid - len : mid, 5, len);
            }
            if (atLimit) {
                g.setColor(LIMIT);
                g.fillRect(x - 1, changeShare >= 0 ? y : y + h - 2, 7, 2);
            }
        }

        /** Free width left of the centred value. */
        private static int roomBesideText(Component c, int w) {
            if (!(c instanceof JLabel)) {
                return 0;
            }
            JLabel label = (JLabel) c;
            String text = label.getText() == null ? "" : label.getText();
            return (w - label.getFontMetrics(label.getFont()).stringWidth(text)) / 2;
        }

        private static Color muted(Component c) {
            Color fg = c.getForeground();
            return new Color(fg.getRed(), fg.getGreen(), fg.getBlue(), 120);
        }

        /** An 8×9 px padlock with its top-left corner at x, y. */
        private static void paintPadlock(Graphics2D g, int x, int y) {
            g.setStroke(new BasicStroke(1.3f));
            g.drawArc(x + 1, y, 5, 6, 0, 180);
            g.drawLine(x + 1, y + 3, x + 1, y + 4);
            g.drawLine(x + 6, y + 3, x + 6, y + 4);
            g.fillRect(x, y + 4, 8, 5);
        }

        @Override
        public Insets getBorderInsets(Component c) {
            return new Insets(0, 0, 0, 0);
        }

        @Override
        public boolean isBorderOpaque() {
            return false;
        }
    }
}
