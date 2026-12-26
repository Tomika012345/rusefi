package com.rusefi.ui.widgets.tune.autotune;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Autofill prompts: A. engine, B. starting point, C. scope and safety. Values that could be read
 * from the tune are marked "from your tune", the rest "guessed". Preview shows the result on the
 * grid; Accept applies it (undoable).
 */
public final class AutofillDialog extends JDialog {
    public interface Host {
        void preview(Autofill.Result result);

        void accept(Autofill.Result result);

        void clearPreview();

        void setAutoUpdate(Autofill.Options options, boolean on, int seconds);

        boolean isAutoUpdating();

        int autoUpdateSeconds();
    }

    private final JComboBox<Autofill.Induction> induction = new JComboBox<>(Autofill.Induction.values());
    private final JSpinner boost = spinner(200, 100, 500, 5);
    private final JComboBox<Autofill.Cams> cams = new JComboBox<>(Autofill.Cams.values());
    private final JComboBox<Autofill.Intake> intake = new JComboBox<>(Autofill.Intake.values());
    private final JComboBox<Autofill.CamProfile> profile = new JComboBox<>(Autofill.CamProfile.values());
    private final JSpinner peak = spinner(4500, 1000, 12000, 100);
    private final JSpinner redline = spinner(6500, 2000, 15000, 100);
    private final JComboBox<Autofill.Start> start = new JComboBox<>(Autofill.Start.values());
    private final JSlider modelVsCurrent = new JSlider(0, 100, 0);
    private final JSlider smoothness = new JSlider(0, 100, 50);
    private final JComboBox<Autofill.Scope> scope = new JComboBox<>(Autofill.Scope.values());
    private final JSpinner richHigh = spinner(8, 0, 30, 0.5);
    private final JSpinner richOverrun = spinner(0, 0, 30, 0.5);
    private final JSpinner richOther = spinner(3, 0, 30, 0.5);
    private final JSpinner richIdle = spinner(0, 0, 30, 0.5);
    private final JCheckBox limitLoad = new JCheckBox("Never above load");
    private final JSpinner maxLoad = spinner(100, 0, 400, 5);
    private final JCheckBox autoUpdate = new JCheckBox("Update automatically every");
    /** Auto-update intervals offered, seconds */
    static final int[] INTERVALS = {30, 60, 120, 300, 600, 1800};
    private final JComboBox<String> interval = new JComboBox<>();
    private final JLabel accuracy = new JLabel(" ");
    private Autofill.Result last;

    AutofillDialog(Window owner, AutotuneSession session, List<int[]> selection, Function<String, Double> tuneValue, Host host) {
        super(owner, "Autofill untuned cells", ModalityType.MODELESS);
        AutotuneSettings st = session.settings();
        richHigh.setValue(st.autofillRichHighLoadPercent);
        richOverrun.setValue(st.autofillRichOverrunPercent);
        richOther.setValue(st.autofillRichOtherPercent);
        richIdle.setValue(st.autofillRichIdlePercent);

        JPanel a = section("A. Engine");
        Double rpmLimit = tuneValue.apply("rpmHardLimit");
        Double vvt = tuneValue.apply("vvtMode1");
        Double boostOn = tuneValue.apply("isBoostControlEnabled");
        row(a, "Induction", induction, boostOn == null ? "guessed" : "from your tune");
        if (boostOn != null && boostOn > 0) {
            induction.setSelectedItem(Autofill.Induction.TURBO);
        }
        row(a, "Max boost (kPa abs)", boost, "guessed");
        row(a, "Cam timing", cams, vvt == null ? "guessed" : "from your tune");
        if (vvt != null && vvt > 0) {
            cams.setSelectedItem(Autofill.Cams.VVT_INTAKE);
        }
        row(a, "Intake", intake, "guessed");
        row(a, "Cam profile", profile, "guessed");
        if (rpmLimit != null && rpmLimit > 2000) {
            redline.setValue(rpmLimit);
            peak.setValue(Math.round(rpmLimit * 0.68 / 100) * 100.0);
        }
        row(a, "Peak torque RPM", peak, "guessed");
        row(a, "Redline", redline, rpmLimit == null ? "guessed" : "from your tune");

        JPanel b = section("B. Starting point");
        row(b, "Start from", start, null);
        row(b, "Model ↔ current values", modelVsCurrent, null);
        row(b, "Smoothness", smoothness, null);

        JPanel c = section("C. Scope and safety");
        row(c, "Fill", scope, null);
        if (selection.isEmpty()) {
            scope.removeItem(Autofill.Scope.SELECTION);
        }
        row(c, "Rich margin: high load %", richHigh, null);
        row(c, "Rich margin: overrun %", richOverrun, null);
        row(c, "Rich margin: other extrapolated %", richOther, null);
        row(c, "Rich margin: idle %", richIdle, null);
        JPanel lim = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        lim.add(limitLoad);
        lim.add(maxLoad);
        row(c, "", lim, null);
        for (int sec : INTERVALS) {
            interval.addItem(sec < 60 ? sec + " s" : sec / 60 + " min");
        }
        int current = host.autoUpdateSeconds();
        int pick = 0;
        for (int i = 0; i < INTERVALS.length; i++) {
            if (Math.abs(INTERVALS[i] - current) < Math.abs(INTERVALS[pick] - current)) {
                pick = i;
            }
        }
        interval.setSelectedIndex(pick);
        autoUpdate.setSelected(host.isAutoUpdating());
        JPanel auto = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
        auto.add(autoUpdate);
        auto.add(interval);
        autoUpdate.setToolTipText("Runs these options again on that interval and accepts the result; the Autofill button counts down while it runs");
        row(c, "", auto, null);
        // switching off, or changing the interval while it runs, applies at once; switching on needs Accept
        autoUpdate.addActionListener(e -> {
            if (!autoUpdate.isSelected() && host.isAutoUpdating()) {
                host.setAutoUpdate(null, false, selectedInterval());
            }
        });
        interval.addActionListener(e -> {
            if (host.isAutoUpdating() && autoUpdate.isSelected()) {
                host.setAutoUpdate(options(selection), true, selectedInterval());
            }
        });

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.add(a);
        body.add(b);
        body.add(c);
        body.add(accuracy);

        JButton preview = new JButton("Preview");
        JButton acceptButton = new JButton("Accept");
        JButton cancel = new JButton("Close");
        acceptButton.setToolTipText("Fills the cells (previews first when you have not), and starts auto-update when ticked");
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        buttons.add(preview);
        buttons.add(acceptButton);
        buttons.add(cancel);
        getContentPane().add(new JScrollPane(body));
        getContentPane().add(buttons, BorderLayout.SOUTH);

        Runnable runPreview = () -> {
            last = new Autofill(session.learner(), session.settings()).run(options(selection));
            host.preview(last);
            accuracy.setText("<html>" + explain(last) + "</html>");
        };
        preview.addActionListener(e -> runPreview.run());
        // Accept is always there: it previews when needed, fills what it can, and starts auto-update even when
        // nothing can be filled yet (it fills by itself once cells are tuned)
        acceptButton.addActionListener(e -> {
            if (last == null) {
                runPreview.run();
            }
            if (!last.values.isEmpty()) {
                host.accept(last);
            } else {
                host.clearPreview();
            }
            host.setAutoUpdate(options(selection), autoUpdate.isSelected(), selectedInterval());
            if (!last.values.isEmpty() || autoUpdate.isSelected()) {
                dispose();
            }
        });
        cancel.addActionListener(e -> {
            host.clearPreview();
            dispose();
        });
        pack();
        setSize(Math.max(getWidth(), 520), Math.min(getHeight(), 760));
        setLocationRelativeTo(owner);
    }

    /** What a preview found, or why there is nothing to fill. */
    static String explain(Autofill.Result r) {
        if (r.anchors == 0) {
            return "Nothing to fill yet: Autofill estimates from tuned cells, and none is tuned yet. "
                + "Tick \"Update automatically\" and Accept: it fills by itself once cells are tuned.";
        }
        if (r.values.isEmpty()) {
            return String.format(Locale.ROOT, "Nothing to fill: every cell in scope is tuned, locked or has data (%d tuned).",
                r.anchors);
        }
        return String.format(Locale.ROOT, "%d cells to fill from %d tuned. Accuracy inside the driven area ± %.1f %%, "
            + "+ %.1f %% per cell further out.", r.values.size(), r.anchors, r.insideError, r.errorPerCell);
    }

    private int selectedInterval() {
        return INTERVALS[Math.max(0, interval.getSelectedIndex())];
    }

    public static void open(Window owner, AutotuneSession session, List<int[]> selection, Function<String, Double> tuneValue, Host host) {
        new AutofillDialog(owner, session, selection, tuneValue, host).setVisible(true);
    }

    Autofill.Options options(List<int[]> selection) {
        Autofill.Options o = new Autofill.Options();
        o.induction = (Autofill.Induction) induction.getSelectedItem();
        o.maxBoostKpa = num(boost);
        o.cams = (Autofill.Cams) cams.getSelectedItem();
        o.intake = (Autofill.Intake) intake.getSelectedItem();
        o.camProfile = (Autofill.CamProfile) profile.getSelectedItem();
        o.peakTorqueRpm = num(peak);
        o.redline = num(redline);
        o.start = (Autofill.Start) start.getSelectedItem();
        o.modelVsCurrent = modelVsCurrent.getValue() / 100.0;
        o.smoothness = smoothness.getValue() / 100.0;
        o.scope = (Autofill.Scope) scope.getSelectedItem();
        o.selection = selection;
        o.richHighLoadPercent = num(richHigh);
        o.richOverrunPercent = num(richOverrun);
        o.richOtherPercent = num(richOther);
        o.richIdlePercent = num(richIdle);
        o.neverAboveLoad = limitLoad.isSelected() ? num(maxLoad) : Double.NaN;
        return o;
    }

    private static double num(JSpinner s) {
        return ((Number) s.getValue()).doubleValue();
    }

    private static JSpinner spinner(double v, double min, double max, double step) {
        return new JSpinner(new SpinnerNumberModel(v, min, max, step));
    }

    private static JPanel section(String title) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createTitledBorder(title));
        return p;
    }

    private static void row(JPanel p, String label, JComponent c, String source) {
        GridBagConstraints g = new GridBagConstraints();
        g.gridy = p.getComponentCount() / 3;
        g.anchor = GridBagConstraints.WEST;
        g.insets = new Insets(2, 6, 2, 8);
        g.gridx = 0;
        p.add(new JLabel(label), g);
        g.gridx = 1;
        p.add(c, g);
        g.gridx = 2;
        JLabel s = new JLabel(source == null ? "" : source);
        s.setForeground("from your tune".equals(source) ? new Color(0x2e7d32) : AutotunePalette.muted()); // [tag:fixed_color] status/data colour with the same meaning in every theme
        s.setFont(s.getFont().deriveFont(Font.ITALIC, 11f));
        p.add(s, g);
    }
}
