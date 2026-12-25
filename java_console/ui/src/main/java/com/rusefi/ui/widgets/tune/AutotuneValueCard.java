package com.rusefi.ui.widgets.tune;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;

/**
 * A value card in the look of Tuning's gauge strip ({@link com.rusefi.ui.widgets.TextGauge}): title and
 * units in the top row, the value large in the middle and, for numbers, the recent history as a faint
 * trace behind it. Used by the VE autotune page for λ vs target, VE error and the autotuner's status.
 */
final class AutotuneValueCard extends JPanel {
    private static final String NONE = "---";

    private final JLabel titleLabel = new JLabel();
    private final JLabel detailLabel = new JLabel();
    private final JLabel unitsLabel = new JLabel();
    private final JLabel valueLabel = new JLabel(NONE);
    private final JPanel header = new JPanel(new BorderLayout());
    private final LiveValueTrace trace = new LiveValueTrace();
    private boolean showTrace;

    AutotuneValueCard(String title, String units) {
        super(new BorderLayout(0, 0));
        TuningStyle.styleLiveValue(this, 3, 8);
        Font base = UIManager.getFont("Label.font");
        if (base != null) {
            titleLabel.setFont(base.deriveFont(Font.PLAIN, base.getSize() - 1f));
            detailLabel.setFont(base.deriveFont(Font.PLAIN, base.getSize() - 1f));
            unitsLabel.setFont(base.deriveFont(Font.PLAIN, base.getSize() - 1f));
            valueLabel.setFont(base.deriveFont(Font.BOLD, base.getSize() + 7f));
        }
        titleLabel.setForeground(TuningStyle.muted());
        detailLabel.setForeground(TuningStyle.muted());
        unitsLabel.setForeground(TuningStyle.muted());
        valueLabel.setForeground(TuningStyle.muted());
        valueLabel.setHorizontalAlignment(SwingConstants.CENTER);
        detailLabel.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0));
        unitsLabel.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0));
        JPanel right = new JPanel(new BorderLayout());
        right.setOpaque(false);
        right.add(detailLabel, BorderLayout.WEST);
        right.add(unitsLabel, BorderLayout.EAST);
        header.setOpaque(false);
        header.add(titleLabel, BorderLayout.CENTER);
        header.add(right, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);
        add(valueLabel, BorderLayout.CENTER);
        setTitle(title, units);
    }

    /** The value's font size over the label font's: smaller for status text than for numbers. */
    void setValueFontStep(float step) {
        Font base = UIManager.getFont("Label.font");
        if (base != null) {
            valueLabel.setFont(base.deriveFont(Font.BOLD, base.getSize() + step));
        }
    }

    void setTitle(String title, String units) {
        titleLabel.setText(title);
        unitsLabel.setText(units == null ? "" : units);
    }

    /** History range of the trace; numbers outside it are clipped. */
    void setRange(double min, double max) {
        trace.setRange(min, max);
        showTrace = true;
    }

    /** A number: shown as {@code text}, added to the trace. */
    void setNumber(double value, String text, String detail, Color colour) {
        if (Double.isFinite(value)) {
            trace.add(value, System.currentTimeMillis());
        }
        setText(Double.isFinite(value) ? text : NONE, detail, Double.isFinite(value) ? colour : TuningStyle.muted());
    }

    void setText(String text, String detail, Color colour) {
        valueLabel.setText(text == null || text.isEmpty() ? NONE : text);
        valueLabel.setForeground(colour == null ? TuningStyle.text() : colour);
        detailLabel.setText(detail == null ? "" : detail);
        repaint();
    }

    void clearHistory() {
        trace.clear();
    }

    String valueTextForTests() {
        return valueLabel.getText();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (!showTrace) {
            return;
        }
        int top = header.getY() + header.getHeight();
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.clip(new RoundRectangle2D.Double(1, 1, getWidth() - 2, getHeight() - 2, TuningStyle.ARC - 1, TuningStyle.ARC - 1));
            trace.paint(g2, new Rectangle(1, top, getWidth() - 2, getHeight() - 1 - top), null,
                valueLabel.getForeground(), false, true, false);
        } finally {
            g2.dispose();
        }
    }
}
