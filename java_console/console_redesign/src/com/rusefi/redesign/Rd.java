package com.rusefi.redesign;

import javax.swing.*;
import javax.swing.border.Border;
import java.awt.*;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The redesigned console's look: a monochrome text screen. Light grey text on black, bright white for
 * what matters, dim grey for frames and hints, inverse video for anything selected, on or in alarm, and
 * one monospaced font throughout. [tag:fixed_color] every colour here is the text-mode palette.
 */
final class Rd {
    private Rd() {
    }

    static final Color BG = Color.BLACK; // [tag:fixed_color]
    static final Color FG = new Color(0xC0C0C0); // [tag:fixed_color]
    static final Color BRIGHT = Color.WHITE; // [tag:fixed_color]
    static final Color DIM = new Color(0x808080); // [tag:fixed_color]
    static final Color LINE = new Color(0x585858); // [tag:fixed_color]
    static final Color GRID = new Color(0x262626); // [tag:fixed_color]

    /** The text size used for nearly everything. */
    static final float TEXT = 13f;

    private static final String MONO_FAMILY = pick("Cascadia Mono", "Consolas", "Lucida Console", "JetBrains Mono",
        "DejaVu Sans Mono", "Courier New");

    static Font mono(float size) {
        return new Font(MONO_FAMILY, Font.PLAIN, 12).deriveFont(size);
    }

    static Font monoBold(float size) {
        return new Font(MONO_FAMILY, Font.BOLD, 12).deriveFont(size);
    }

    private static String pick(String... families) {
        Set<String> installed = new HashSet<>(Arrays.asList(
            GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String family : families) {
            if (installed.contains(family)) {
                return family;
            }
        }
        return Font.MONOSPACED;
    }

    static Border line(int top, int left, int bottom, int right) {
        return BorderFactory.createMatteBorder(top, left, bottom, right, LINE);
    }

    static JLabel label(String text, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(mono(TEXT));
        l.setForeground(color);
        return l;
    }

    static JPanel panel(LayoutManager layout) {
        JPanel p = new JPanel(layout);
        p.setBackground(BG);
        p.setOpaque(true);
        return p;
    }

    /** A section title the text-mode way: bright capitals between frame lines. */
    static JComponent heading(String title) {
        JPanel p = panel(new BorderLayout());
        p.setBorder(BorderFactory.createCompoundBorder(line(1, 0, 1, 0), BorderFactory.createEmptyBorder(3, 8, 3, 8)));
        p.add(label(title.toUpperCase(Locale.ROOT), BRIGHT), BorderLayout.WEST);
        return p;
    }

    /** Text is antialiased so the screen font stays legible; lines and bars stay hard-edged. */
    static void text(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
    }

    static String format(double value, int decimals) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return "---";
        }
        decimals = Math.max(0, Math.min(4, decimals));
        return String.format(Locale.ROOT, "%." + decimals + "f", value);
    }

    static String trim(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-6) {
            return String.valueOf((long) Math.rint(v));
        }
        String s = String.format(Locale.ROOT, "%.2f", v);
        return s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    static String fit(String text, FontMetrics fm, double width) {
        if (text == null) {
            return "";
        }
        if (fm.stringWidth(text) <= width) {
            return text;
        }
        String t = text;
        while (t.length() > 1 && fm.stringWidth(t + "~") > width) {
            t = t.substring(0, t.length() - 1);
        }
        return t + "~";
    }

    static JScrollPane scroll(JComponent view) {
        JScrollPane sp = new JScrollPane(view);
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.getViewport().setBackground(BG);
        sp.setBackground(BG);
        sp.getVerticalScrollBar().setUnitIncrement(16);
        sp.getVerticalScrollBar().setPreferredSize(new Dimension(8, 0));
        sp.getHorizontalScrollBar().setPreferredSize(new Dimension(0, 8));
        return sp;
    }
}
