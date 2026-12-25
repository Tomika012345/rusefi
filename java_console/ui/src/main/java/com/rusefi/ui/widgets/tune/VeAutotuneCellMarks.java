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
 * tuning-status colours (or the editor's usual value colours), a padlock and frame on locked cells
 * ("A" when locked automatically), an orange frame on drifting cells, a stroke through cells outside
 * the allowed area, previews in italics, and a tooltip with
 * the cell's statistics.
 */
final class VeAutotuneCellMarks implements TuningTableView.CellDecorator {
    private static final Color LOCK = new Color(0x3f6fb5); // [tag:fixed_color] status/data colour with the same meaning in every theme
    private static final Color DRIFT = new Color(0xef6c00); // [tag:fixed_color] status/data colour with the same meaning in every theme
    private static final Color PREVIEW = new Color(0x5e35b1); // [tag:fixed_color] status/data colour with the same meaning in every theme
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
        if (locked || drifting || outside) {
            Border marks = new Marks(locked, status == VeLearner.Status.AUTO_LOCKED, drifting, outside);
            Border current = cell.getBorder();
            cell.setBorder(current == null ? marks : BorderFactory.createCompoundBorder(current, marks));
        }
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

    /** Frames and glyphs over the cell; no insets, so the value stays where the editor centred it. */
    private static final class Marks implements Border {
        private final boolean locked;
        private final boolean auto;
        private final boolean drifting;
        private final boolean outside;
        Marks(boolean locked, boolean auto, boolean drifting, boolean outside) {
            this.locked = locked;
            this.auto = auto;
            this.drifting = drifting;
            this.outside = outside;
        }

        @Override
        public void paintBorder(Component c, Graphics g0, int x, int y, int w, int h) {
            Graphics2D g = (Graphics2D) g0.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                if (outside) {
                    g.setColor(OUTSIDE);
                    g.setStroke(new BasicStroke(1f));
                    g.drawLine(x, y + h - 1, x + w - 1, y);
                }
                if (drifting) {
                    g.setColor(DRIFT);
                    g.setStroke(new BasicStroke(2f));
                    g.drawRect(x + 1, y + 1, w - 3, h - 3);
                    g.setFont(c.getFont().deriveFont(Font.BOLD, 11f));
                    g.drawString("!", x + w - 8, y + 12);
                }
                if (locked) {
                    g.setColor(LOCK);
                    g.setStroke(new BasicStroke(1.5f));
                    g.drawRect(x + 1, y + 1, w - 3, h - 3);
                    if (roomBesideText(c, w) >= 12 && h >= 14) {
                        paintPadlock(g, x + 3, y + (h - 9) / 2);
                    } else {
                        // a narrow cell: a corner tab instead, so the glyph never covers the value
                        g.fillPolygon(new int[]{x + 1, x + 7, x + 1}, new int[]{y + 1, y + 1, y + 7}, 3);
                    }
                    if (auto) {
                        g.setFont(c.getFont().deriveFont(Font.BOLD, 9f));
                        g.drawString("A", x + w - 9, y + 11);
                    }
                }
            } finally {
                g.dispose();
            }
        }

        /** Free width left of the centred value. */
        private static int roomBesideText(Component c, int w) {
            if (!(c instanceof JLabel)) {
                return 0;
            }
            JLabel label = (JLabel) c;
            int text = label.getFontMetrics(label.getFont()).stringWidth(label.getText() == null ? "" : label.getText());
            return (w - text) / 2;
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
