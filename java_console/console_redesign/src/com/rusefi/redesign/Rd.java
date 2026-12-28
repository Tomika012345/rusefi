package com.rusefi.redesign;

import javax.swing.*;
import javax.swing.border.Border;
import java.awt.*;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * The redesigned console's look: one fixed dark palette, the design's own, independent of the console theme.
 * [tag:fixed_color] every colour here is the design's palette.
 */
final class Rd {
    private Rd() {
    }

    static final Color BG = new Color(0x0A0A0A);
    static final Color PANEL = new Color(0x0A0A0A);
    static final Color HOVER = new Color(0x141414);
    static final Color RAISED = new Color(0x1C1C1C);
    static final Color LINE = new Color(0x2A2A2A);
    static final Color GRID = new Color(0x1C1C1C);
    static final Color TEXT = new Color(0xE8E8E8);
    static final Color TEXT_2 = new Color(0xBDBDBD);
    static final Color MUTED = new Color(0x8C8C8C);
    static final Color FAINT = new Color(0x6A6A6A);
    static final Color DISABLED = new Color(0x555555);
    static final Color ACCENT = new Color(0x3B8BFF);
    static final Color LINK = new Color(0x5B9BFF);
    static final Color BRAND = new Color(0xFF9F1A);
    static final Color AMBER = new Color(0xF5A524);
    static final Color RED = new Color(0xE04848);
    static final Color RED_BRIGHT = new Color(0xFF4F4F);
    static final Color GREEN = new Color(0x4CC37A);
    static final Color GREEN_TEXT = new Color(0x7FD69B);
    static final Color ON_BG = new Color(0x1E5A36);
    static final Color ON_LINE = new Color(0x2E7D4F);
    static final Color INFO_BG = new Color(0x1F3A66);
    static final Color INFO_LINE = new Color(0x2F6FDF);
    static final Color WARN_BG = new Color(0x5A4A12);
    static final Color WARN_LINE = new Color(0x8A6D1A);
    static final Color ALERT_BG = new Color(0x5A1A1E);
    static final Color ALERT_LINE = new Color(0x8C4040);

    static final Color TRACE_RPM = new Color(0xF5A524);
    static final Color TRACE_MAP = new Color(0x34C6F4);
    static final Color TRACE_LAMBDA = new Color(0xC08CFF);
    static final Color TRACE_IGN = new Color(0x7FD69B);

    // gauge face
    static final Color GAUGE_BEZEL = new Color(0x23262B);
    static final Color GAUGE_FACE = new Color(0x15181C);
    static final Color GAUGE_HUB_TOP = new Color(0x2C3036);
    static final Color GAUGE_HUB_BOTTOM = new Color(0x1A1D21);
    static final Color GAUGE_TICK = new Color(0x9AA0A8);

    private static final String UI_FAMILY = pick("Segoe UI Variable Text", "Segoe UI", "Inter", "Helvetica Neue", "Arial");
    private static final String MONO_FAMILY = pick("Cascadia Mono", "Consolas", "JetBrains Mono", "DejaVu Sans Mono");

    static Font ui(float size) {
        return new Font(UI_FAMILY, Font.PLAIN, 12).deriveFont(size);
    }

    static Font uiBold(float size) {
        return new Font(UI_FAMILY, Font.BOLD, 12).deriveFont(size);
    }

    static Font mono(float size) {
        return new Font(MONO_FAMILY, Font.PLAIN, 12).deriveFont(size);
    }

    private static String pick(String... families) {
        Set<String> installed = new HashSet<>(Arrays.asList(
            GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String family : families) {
            if (installed.contains(family)) {
                return family;
            }
        }
        return Font.SANS_SERIF;
    }

    static Border line(int top, int left, int bottom, int right) {
        return BorderFactory.createMatteBorder(top, left, bottom, right, LINE);
    }

    static JLabel label(String text, Font font, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(font);
        l.setForeground(color);
        return l;
    }

    static JPanel panel(LayoutManager layout) {
        JPanel p = new JPanel(layout);
        p.setBackground(PANEL);
        p.setOpaque(true);
        return p;
    }

    /** A section heading: "Status   drag to reorder" style, with a hairline under it. */
    static JComponent heading(String title, String hint) {
        JPanel p = panel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        p.setBorder(BorderFactory.createCompoundBorder(line(0, 0, 1, 0), BorderFactory.createEmptyBorder(5, 8, 5, 8)));
        p.add(label(title, ui(13f), TEXT));
        if (hint != null) {
            JLabel h = label("   " + hint, ui(11.5f), MUTED);
            p.add(h);
        }
        return p;
    }

    static void antialias(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
    }

    static String format(double value, int decimals) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return "—";
        }
        decimals = Math.max(0, Math.min(4, decimals));
        return String.format(java.util.Locale.ROOT, "%." + decimals + "f", value);
    }

    /** A dark scroll pane with the design's thin scrollbar. */
    static JScrollPane scroll(JComponent view) {
        JScrollPane sp = new JScrollPane(view);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.getViewport().setBackground(PANEL);
        sp.setBackground(PANEL);
        sp.getVerticalScrollBar().setUnitIncrement(16);
        sp.getVerticalScrollBar().setPreferredSize(new Dimension(8, 0));
        sp.getHorizontalScrollBar().setPreferredSize(new Dimension(0, 8));
        return sp;
    }
}
