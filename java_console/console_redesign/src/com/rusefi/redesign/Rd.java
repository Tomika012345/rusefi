package com.rusefi.redesign;

import javax.swing.*;
import javax.swing.border.Border;
import java.awt.*;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The redesigned console's look: flat and quiet. Soft dark greys, a sans-serif font for labels and a
 * monospaced one for numbers, and colour only where it means something: blue for the current page and
 * values, green for on, amber for warnings, red for alarms. [tag:fixed_color] every colour here is the
 * redesign's own palette, independent of the console theme.
 */
final class Rd {
    private Rd() {
    }

    static final Color BG = new Color(0x0C0C0C); // [tag:fixed_color]
    static final Color PANEL = new Color(0x121212); // [tag:fixed_color]
    static final Color HOVER = new Color(0x1E1E1E); // [tag:fixed_color]
    static final Color LINE = new Color(0x2A2A2A); // [tag:fixed_color]
    static final Color GRID = new Color(0x1F1F1F); // [tag:fixed_color]
    static final Color TRACK = new Color(0x2C2C2C); // [tag:fixed_color]
    static final Color FG = new Color(0xCFCFCF); // [tag:fixed_color]
    static final Color BRIGHT = new Color(0xF2F2F2); // [tag:fixed_color]
    static final Color DIM = new Color(0x8A8A8A); // [tag:fixed_color]
    static final Color DISABLED = new Color(0x505050); // [tag:fixed_color]

    static final Color ACCENT = new Color(0x5B9BFF); // [tag:fixed_color]
    static final Color ON = new Color(0x4CC37A); // [tag:fixed_color]
    static final Color ON_BG = new Color(0x15301F); // [tag:fixed_color]
    static final Color WARN = new Color(0xF5A524); // [tag:fixed_color]
    static final Color WARN_BG = new Color(0x33270D); // [tag:fixed_color]
    static final Color ALERT = new Color(0xFF5A5A); // [tag:fixed_color]
    static final Color ALERT_BG = new Color(0x3A1517); // [tag:fixed_color]
    static final Color INFO_BG = new Color(0x15233D); // [tag:fixed_color]

    static final Color TRACE_RPM = new Color(0xE0B04A); // [tag:fixed_color]
    static final Color TRACE_MAP = new Color(0x5BB8D6); // [tag:fixed_color]
    static final Color TRACE_LAMBDA = new Color(0xB39AE0); // [tag:fixed_color]
    static final Color TRACE_IGN = new Color(0x7FC79A); // [tag:fixed_color]

    /** The text size used for nearly everything. */
    static final float TEXT = 13f;

    private static final String UI_FAMILY = pick("Segoe UI", "Inter", "Helvetica Neue", "Arial", "DejaVu Sans");
    private static final String MONO_FAMILY = pick("Cascadia Mono", "Consolas", "JetBrains Mono", "DejaVu Sans Mono",
        "Courier New");

    static Font ui(float size) {
        return new Font(UI_FAMILY, Font.PLAIN, 12).deriveFont(size);
    }

    static Font uiBold(float size) {
        return new Font(UI_FAMILY, Font.BOLD, 12).deriveFont(size);
    }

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
        return Font.SANS_SERIF;
    }

    /** The colour of a gauge zone: 0 normal, 1 warning, 2 danger. */
    static Color zoneColor(int zone, Color normal) {
        return zone == 2 ? ALERT : zone == 1 ? WARN : normal;
    }

    static Border line(int top, int left, int bottom, int right) {
        return BorderFactory.createMatteBorder(top, left, bottom, right, LINE);
    }

    static JLabel label(String text, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(ui(TEXT));
        l.setForeground(color);
        return l;
    }

    static JPanel panel(LayoutManager layout) {
        JPanel p = new JPanel(layout);
        p.setBackground(BG);
        p.setOpaque(true);
        return p;
    }

    /** A section title: small dim capitals over a hairline. */
    static JComponent heading(String title) {
        JPanel p = panel(new BorderLayout());
        p.setBorder(BorderFactory.createCompoundBorder(line(1, 0, 1, 0), BorderFactory.createEmptyBorder(4, 10, 4, 10)));
        JLabel l = label(title.toUpperCase(Locale.ROOT), DIM);
        l.setFont(uiBold(11f));
        p.add(l, BorderLayout.WEST);
        return p;
    }

    static void text(Graphics2D g) {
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
        return String.format(Locale.ROOT, "%." + decimals + "f", value);
    }

    static String trim(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-6) {
            return String.valueOf((long) Math.rint(v));
        }
        String s = String.format(Locale.ROOT, "%.2f", v);
        return s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    /** A round 1, 2, 2.5 or 5 × 10ⁿ step near raw, for scale labels. */
    static double niceStep(double raw) {
        if (raw <= 0 || Double.isNaN(raw)) {
            return 1;
        }
        double p = Math.pow(10, Math.floor(Math.log10(raw)));
        double f = raw / p;
        double nice = f <= 1 ? 1 : f <= 2 ? 2 : f <= 2.5 ? 2.5 : f <= 5 ? 5 : 10;
        return nice * p;
    }

    static String fit(String text, FontMetrics fm, double width) {
        if (text == null) {
            return "";
        }
        if (fm.stringWidth(text) <= width) {
            return text;
        }
        String t = text;
        while (t.length() > 1 && fm.stringWidth(t + "…") > width) {
            t = t.substring(0, t.length() - 1);
        }
        return t + "…";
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
