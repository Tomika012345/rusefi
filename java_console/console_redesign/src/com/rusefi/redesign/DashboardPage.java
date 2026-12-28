package com.rusefi.redesign;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * The Dashboard page: a row of eight round gauges, the graph log of the main channels over the last
 * fifteen seconds, and a side column with status chips, live values and ECU messages.
 */
final class DashboardPage extends JPanel {
    /** Gauge slots: short title, then INI gauge names, preferred first. */
    private static final String[][] GAUGES = {
        {"RPM", "RPMGauge"},
        {"Manifold pressure", "MAPGauge"},
        {"Lambda 1", "lambda1Gauge", "Lambda1Gauge", "selectedAfrLambda1Gauge", "afr1Gauge"},
        {"Ignition advance", "correctedIgnAdvGauge", "ignitionAdvanceGauge", "timingGauge"},
        {"Coolant temp", "CLTGauge"},
        {"Throttle position", "TPSGauge"},
        {"Injector duty", "injectorDutyCycleGauge"},
        {"Battery voltage", "VBattGauge"},
    };
    private static final String[][] EXTRA_VALUES = {
        {"Intake air temp", "IATGauge"},
        {"Oil pressure", "oilPressureGauge", "OilPressGauge"},
        {"Injector pulse", "actualLastInjectionGauge"},
        {"Trigger errors", "triggerErrorsCounterGauge"},
    };
    private static final Color[] TRACE_COLORS = {Rd.TRACE_RPM, Rd.TRACE_MAP, Rd.TRACE_LAMBDA, Rd.TRACE_IGN};
    private static final String[] TRACE_LABELS = {"RPM", "MAP", "Lambda", "Ignition °"};

    private final LiveData data;
    private final JPanel gaugeRow = new JPanel(new GridLayout(1, 0, 1, 0));
    private final List<RoundGauge> gauges = new ArrayList<>();
    private final GraphLog graph;
    private final StatusGrid status;
    private final ValuesList values;
    private final MessagesList messages = new MessagesList();
    private final JButton pause;

    DashboardPage(LiveData data) {
        super(new BorderLayout(1, 0));
        this.data = data;
        setBackground(Rd.LINE);
        graph = new GraphLog(data);
        status = new StatusGrid(data);
        values = new ValuesList(data);

        gaugeRow.setBackground(Rd.LINE);
        gaugeRow.setPreferredSize(new Dimension(800, 200));

        JPanel left = new JPanel(new BorderLayout(0, 1));
        left.setBackground(Rd.LINE);
        left.add(gaugeRow, BorderLayout.NORTH);

        JPanel graphPanel = Rd.panel(new BorderLayout());
        JPanel graphHead = Rd.panel(new BorderLayout());
        graphHead.setBorder(BorderFactory.createCompoundBorder(Rd.line(0, 0, 1, 0), BorderFactory.createEmptyBorder(4, 8, 4, 6)));
        JPanel title = Rd.panel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        title.add(Rd.label("Graph log", Rd.ui(13f), Rd.TEXT));
        title.add(Rd.label("   last " + LiveData.HISTORY_SECONDS + " s · " + LiveData.RATE_HZ + " Hz", Rd.ui(12f), Rd.MUTED));
        graphHead.add(title, BorderLayout.WEST);
        pause = new IconButton(IconButton.Glyph.PAUSE, "Pause the graph log");
        pause.addActionListener(e -> {
            data.setPaused(!data.isPaused());
            ((IconButton) pause).setGlyph(data.isPaused() ? IconButton.Glyph.PLAY : IconButton.Glyph.PAUSE);
            pause.setToolTipText(data.isPaused() ? "Resume the graph log" : "Pause the graph log");
        });
        graphHead.add(pause, BorderLayout.EAST);
        graphPanel.add(graphHead, BorderLayout.NORTH);
        graphPanel.add(graph, BorderLayout.CENTER);
        left.add(graphPanel, BorderLayout.CENTER);
        add(left, BorderLayout.CENTER);

        JPanel side = new JPanel(new GridBagLayout());
        side.setBackground(Rd.PANEL);
        side.setPreferredSize(new Dimension(330, 400));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.fill = GridBagConstraints.BOTH;
        c.weightx = 1;
        c.gridy = 0;
        side.add(Rd.heading("Status", null), c);
        c.gridy = 1;
        c.weighty = 0.6;
        JScrollPane statusScroll = Rd.scroll(status);
        statusScroll.setPreferredSize(new Dimension(330, 260));
        statusScroll.setMinimumSize(new Dimension(200, 120));
        side.add(statusScroll, c);
        c.gridy = 2;
        c.weighty = 0;
        JComponent valuesHead = Rd.heading("VALUES", null);
        valuesHead.setBorder(BorderFactory.createCompoundBorder(Rd.line(1, 0, 0, 0), BorderFactory.createEmptyBorder(5, 8, 2, 8)));
        ((JLabel) valuesHead.getComponent(0)).setFont(Rd.ui(11.5f));
        ((JLabel) valuesHead.getComponent(0)).setForeground(Rd.MUTED);
        side.add(valuesHead, c);
        c.gridy = 3;
        side.add(values, c);
        c.gridy = 4;
        JComponent messagesHead = Rd.heading("ECU messages", null);
        messagesHead.setBorder(BorderFactory.createCompoundBorder(Rd.line(1, 0, 1, 0), BorderFactory.createEmptyBorder(5, 8, 5, 8)));
        side.add(messagesHead, c);
        c.gridy = 5;
        c.weighty = 0.4;
        JScrollPane messagesScroll = Rd.scroll(messages);
        messagesScroll.setPreferredSize(new Dimension(330, 100));
        messagesScroll.setMinimumSize(new Dimension(200, 60));
        side.add(messagesScroll, c);
        add(side, BorderLayout.EAST);
    }

    void setModel(IniFileModel ini, ConfigurationImage image) {
        gaugeRow.removeAll();
        gauges.clear();
        List<GaugeSpec> rows = new ArrayList<>();
        List<GaugeGraphSlot> graphSlots = new ArrayList<>();
        for (int i = 0; i < GAUGES.length; i++) {
            String[] slot = GAUGES[i];
            GaugeSpec spec = GaugeSpec.find(ini, image, slot[0], tail(slot));
            if (spec != null && i == 3 && spec.max - spec.min > 100) {
                // the INI's ±100° timing gauge: show the range an engine runs in
                spec = spec.withRange(-10, 50);
            }
            JPanel cell = Rd.panel(new BorderLayout());
            cell.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
            RoundGauge gauge = new RoundGauge(spec);
            gauges.add(gauge);
            cell.add(gauge, BorderLayout.CENTER);
            gaugeRow.add(cell);
            if (spec != null) {
                data.want(spec.channel);
                rows.add(spec);
                if (i < 4) {
                    graphSlots.add(new GaugeGraphSlot(i, spec));
                }
            }
        }
        for (String[] slot : EXTRA_VALUES) {
            GaugeSpec spec = GaugeSpec.find(ini, image, slot[0], tail(slot));
            if (spec != null) {
                rows.add(spec);
            }
        }
        List<GraphLog.Trace> traces = new ArrayList<>();
        for (GaugeGraphSlot s : graphSlots) {
            String label = TRACE_LABELS[s.index];
            if (s.index == 1 && !s.spec.units.isEmpty()) {
                label = label + " " + s.spec.units;
            }
            if (s.index == 2 && s.spec.units.toUpperCase().contains("AFR")) {
                label = "AFR";
            }
            traces.add(new GraphLog.Trace(s.spec.channel, label, TRACE_COLORS[s.index], s.spec.min, s.spec.max, s.spec.decimals));
        }
        graph.setTraces(traces);
        values.setRows(rows);
        status.setModel(ini, image);
        gaugeRow.revalidate();
        gaugeRow.repaint();
    }

    void setImage(ConfigurationImage image) {
        status.setImage(image);
    }

    void refresh() {
        for (RoundGauge g : gauges) {
            if (g.spec() != null) {
                g.setValue(data.value(g.spec().channel));
            }
        }
    }

    MessagesList messages() {
        return messages;
    }

    StatusGrid statusForTests() {
        return status;
    }

    List<RoundGauge> gaugesForTests() {
        return gauges;
    }

    private static String[] tail(String[] a) {
        String[] out = new String[a.length - 1];
        System.arraycopy(a, 1, out, 0, out.length);
        return out;
    }

    private static final class GaugeGraphSlot {
        final int index;
        final GaugeSpec spec;

        GaugeGraphSlot(int index, GaugeSpec spec) {
            this.index = index;
            this.spec = spec;
        }
    }
}
