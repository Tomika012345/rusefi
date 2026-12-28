package com.rusefi.redesign;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IndicatorModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TsStringFunction;
import com.opensr5.ini.field.IniField;

import javax.swing.*;
import java.awt.*;
import java.util.*;
import java.util.List;

/**
 * The INI's front-page indicators as the design's two-column status chips. An indicator reads tune values
 * from the current tune and output channels from the live data; its on/off colours come from the INI.
 */
final class StatusGrid extends JPanel {
    enum Tone { OFF, ON, INFO, WARN, ALERT }

    private final LiveData data;
    private final List<IndicatorModel> indicators = new ArrayList<>();
    private final List<Chip> chips = new ArrayList<>();
    private final List<Set<String>> variables = new ArrayList<>();
    private IniFileModel ini;
    private ConfigurationImage image;

    StatusGrid(LiveData data) {
        super(new GridLayout(0, 2, 6, 3));
        this.data = data;
        setBackground(Rd.BG);
        setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        data.addListener(this::refresh);
    }

    void setModel(IniFileModel ini, ConfigurationImage image) {
        this.ini = ini;
        this.image = image;
        removeAll();
        indicators.clear();
        chips.clear();
        variables.clear();
        if (ini != null && ini.getFrontPage() != null) {
            for (IndicatorModel indicator : ini.getFrontPage().getIndicators()) {
                Set<String> vars = new HashSet<>(ExpressionEvaluator.extractVariables(indicator.getExpression()));
                addLabelVariables(vars, indicator.getOnLabel());
                addLabelVariables(vars, indicator.getOffLabel());
                for (String v : vars) {
                    if (!ini.findIniField(v).isPresent()) {
                        data.want(v);
                    }
                }
                indicators.add(indicator);
                variables.add(vars);
                chips.add(new Chip());
            }
        }
        refresh();
        revalidate();
        repaint();
    }

    void setImage(ConfigurationImage image) {
        this.image = image;
    }

    int countForTests() {
        return getComponentCount();
    }

    List<Chip> shownForTests() {
        List<Chip> out = new ArrayList<>();
        for (Component c : getComponents()) {
            out.add((Chip) c);
        }
        return out;
    }

    private void refresh() {
        for (int i = 0; i < indicators.size(); i++) {
            IndicatorModel indicator = indicators.get(i);
            Map<String, Double> context = new HashMap<>();
            for (String var : variables.get(i)) {
                Optional<IniField> field = ini.findIniField(var);
                if (field.isPresent()) {
                    if (image != null) {
                        Double v = image.readNumericValue(field.get());
                        if (v != null) {
                            context.put(var, v);
                        }
                    }
                    continue;
                }
                double v = data.value(var);
                if (!Double.isNaN(v)) {
                    context.put(var, v);
                }
            }
            Boolean active;
            try {
                active = ExpressionEvaluator.evaluateBooleanExpression(indicator.getExpression(), context);
            } catch (RuntimeException e) {
                active = null;
            }
            boolean on = Boolean.TRUE.equals(active);
            String text = label(on ? indicator.getOnLabel() : indicator.getOffLabel(), context);
            Tone tone = toneOf(on ? indicator.getOnBg() : indicator.getOffBg(), on);
            chips.get(i).show(text.trim().isEmpty() ? "" : text, active == null ? Tone.OFF : tone);
        }
        relayout();
    }

    /** Chips with no text (an INI indicator with an empty off label) leave no gap in the grid. */
    private void relayout() {
        List<Chip> shown = new ArrayList<>();
        for (Chip chip : chips) {
            if (!chip.text().isEmpty()) {
                shown.add(chip);
            }
        }
        boolean same = shown.size() == getComponentCount();
        for (int i = 0; same && i < shown.size(); i++) {
            same = getComponent(i) == shown.get(i);
        }
        if (!same) {
            removeAll();
            for (Chip chip : shown) {
                add(chip);
            }
            revalidate();
            repaint();
        }
    }

    /** The INI's background colour, read as the design's tones. */
    static Tone toneOf(String bg, boolean on) {
        String c = bg == null ? "" : bg.trim().toLowerCase(Locale.ROOT);
        switch (c) {
            case "green":
                return Tone.ON;
            case "yellow":
                return Tone.WARN;
            case "red":
                return Tone.ALERT;
            case "blue":
                return Tone.INFO;
            default:
                return on && !"black".equals(c) && !"white".equals(c) ? Tone.ON : Tone.OFF;
        }
    }

    private String label(String raw, Map<String, Double> context) {
        if (raw == null) {
            return "";
        }
        if (TsStringFunction.containsStringFunction(raw)) {
            try {
                String resolved = TsStringFunction.resolve(raw, ini, image, context);
                return resolved == null ? "" : resolved;
            } catch (RuntimeException e) {
                return "";
            }
        }
        String t = raw.trim();
        if (t.startsWith("{")) {
            t = t.replaceAll("^\\{\\s*", "").replaceAll("\\s*}$", "").trim();
        }
        return t;
    }

    private static void addLabelVariables(Set<String> vars, String label) {
        if (label != null && TsStringFunction.containsStringFunction(label)) {
            vars.addAll(ExpressionEvaluator.extractVariables(label));
        }
    }

    static final class Chip extends JComponent {
        private String text = "";
        private Tone tone = Tone.OFF;

        Chip() {
            setFont(Rd.ui(Rd.TEXT - 1));
            setPreferredSize(new Dimension(150, 21));
        }

        void show(String text, Tone tone) {
            if (!text.equals(this.text) || tone != this.tone) {
                this.text = text;
                this.tone = tone;
                setToolTipText(text);
                repaint();
            }
        }

        Tone tone() {
            return tone;
        }

        String text() {
            return text;
        }

        /**
         * Off reads as plain dim text; on is green, information blue, a warning amber and an error red,
         * each as a tinted chip with a coloured mark at its left edge.
         */
        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            Rd.text(g);
            int w = getWidth(), h = getHeight();
            Color bg, mark, fg;
            switch (tone) {
                case ON:
                    bg = Rd.ON_BG; mark = Rd.ON; fg = Rd.BRIGHT;
                    break;
                case INFO:
                    bg = Rd.INFO_BG; mark = Rd.ACCENT; fg = Rd.BRIGHT;
                    break;
                case WARN:
                    bg = Rd.WARN_BG; mark = Rd.WARN; fg = Rd.WARN;
                    break;
                case ALERT:
                    bg = Rd.ALERT_BG; mark = Rd.ALERT; fg = Rd.ALERT;
                    break;
                default:
                    bg = Rd.BG; mark = null; fg = Rd.DIM;
            }
            g.setColor(Rd.BG);
            g.fillRect(0, 0, w, h);
            g.setColor(bg);
            g.fillRoundRect(0, 0, w, h, 4, 4);
            if (mark != null) {
                g.setColor(mark);
                g.fillRect(0, 2, 3, h - 4);
            }
            g.setFont(getFont());
            FontMetrics fm = g.getFontMetrics();
            g.setColor(fg);
            g.drawString(Rd.fit(text, fm, w - 14), 9, (h + fm.getAscent() - fm.getDescent()) / 2);
            g.dispose();
        }
    }
}
