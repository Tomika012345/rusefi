package com.rusefi.redesign;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * The Dashboard page: a row of eight text gauges, the graph log of the main channels over the last
 * fifteen seconds, and a side column with status, live values and ECU messages.
 */
final class DashboardPage extends JPanel {
    /** Gauge slots: short title, then INI gauge names, preferred first. */
    private static final String[][] GAUGES = {
        {"RPM", "RPMGauge"},
        {"MAP", "MAPGauge"},
        {"Lambda", "lambda1Gauge", "Lambda1Gauge", "selectedAfrLambda1Gauge", "afr1Gauge"},
        {"Ignition", "correctedIgnAdvGauge", "ignitionAdvanceGauge", "timingGauge"},
        {"Coolant", "CLTGauge"},
        {"Throttle", "TPSGauge"},
        {"Inj duty", "injectorDutyCycleGauge"},
        {"Battery", "VBattGauge"},
    };
    private static final String[][] EXTRA_VALUES = {
        {"Intake air", "IATGauge"},
        {"Oil pressure", "oilPressureGauge", "OilPressGauge"},
        {"Inj pulse", "actualLastInjectionGauge"},
        {"Trigger errors", "triggerErrorsCounterGauge"},
    };
    private static final Color[] TRACE_COLORS = {Rd.TRACE_RPM, Rd.TRACE_MAP, Rd.TRACE_LAMBDA, Rd.TRACE_IGN};
    private static final String[] TRACE_LABELS = {"RPM", "MAP", "Lambda", "Ignition"};

    private final LiveData data;
    private final JPanel gaugeRow = new JPanel(new GridLayout(1, 0, 0, 0));
    private final List<ArcGauge> gauges = new ArrayList<>();
    private final GraphLog graph;
    private final StatusGrid status;
    private final ValuesList values;
    private final MessagesList messages = new MessagesList();

    DashboardPage(LiveData data) {
        super(new BorderLayout());
        this.data = data;
        setBackground(Rd.BG);
        graph = new GraphLog(data);
        status = new StatusGrid(data);
        values = new ValuesList(data);

        gaugeRow.setBackground(Rd.BG);
        gaugeRow.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
        gaugeRow.setPreferredSize(new Dimension(800, 136));

        JPanel left = Rd.panel(new BorderLayout());
        left.add(gaugeRow, BorderLayout.NORTH);

        JPanel graphPanel = Rd.panel(new BorderLayout());
        JPanel graphHead = Rd.panel(new BorderLayout());
        graphHead.setBorder(BorderFactory.createCompoundBorder(Rd.line(1, 0, 1, 0), BorderFactory.createEmptyBorder(2, 10, 2, 4)));
        JPanel graphTitle = Rd.panel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        JLabel graphLabel = Rd.label("GRAPH LOG", Rd.DIM);
        graphLabel.setFont(Rd.uiBold(11f));
        graphTitle.add(graphLabel);
        graphTitle.add(Rd.label("   last " + LiveData.HISTORY_SECONDS + " s · " + LiveData.RATE_HZ + " Hz", Rd.DISABLED));
        graphHead.add(graphTitle, BorderLayout.WEST);
        FlatButton pause = new FlatButton("Pause", "Freeze the graph log");
        pause.addActionListener(e -> {
            data.setPaused(!data.isPaused());
            pause.setText(data.isPaused() ? "Resume" : "Pause");
        });
        graphHead.add(pause, BorderLayout.EAST);
        graphPanel.add(graphHead, BorderLayout.NORTH);
        graphPanel.add(graph, BorderLayout.CENTER);
        left.add(graphPanel, BorderLayout.CENTER);
        add(left, BorderLayout.CENTER);

        JPanel side = Rd.panel(new GridBagLayout());
        side.setBorder(Rd.line(0, 1, 0, 0));
        side.setPreferredSize(new Dimension(360, 400));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.fill = GridBagConstraints.BOTH;
        c.weightx = 1;
        c.gridy = 0;
        JComponent statusHead = Rd.heading("Status");
        statusHead.setBorder(BorderFactory.createCompoundBorder(Rd.line(0, 0, 1, 0), BorderFactory.createEmptyBorder(4, 10, 4, 10)));
        side.add(statusHead, c);
        c.gridy = 1;
        c.weighty = 0.6;
        JScrollPane statusScroll = Rd.scroll(status);
        statusScroll.setPreferredSize(new Dimension(360, 260));
        statusScroll.setMinimumSize(new Dimension(200, 120));
        side.add(statusScroll, c);
        c.gridy = 2;
        c.weighty = 0;
        side.add(Rd.heading("Values"), c);
        c.gridy = 3;
        side.add(values, c);
        c.gridy = 4;
        side.add(Rd.heading("ECU messages"), c);
        c.gridy = 5;
        c.weighty = 0.4;
        JScrollPane messagesScroll = Rd.scroll(messages);
        messagesScroll.setPreferredSize(new Dimension(360, 100));
        messagesScroll.setMinimumSize(new Dimension(200, 60));
        side.add(messagesScroll, c);
        add(side, BorderLayout.EAST);
    }

    void setModel(IniFileModel ini, ConfigurationImage image) {
        gaugeRow.removeAll();
        gauges.clear();
        List<GaugeSpec> rows = new ArrayList<>();
        List<GraphLog.Trace> traces = new ArrayList<>();
        for (int i = 0; i < GAUGES.length; i++) {
            String[] slot = GAUGES[i];
            GaugeSpec spec = GaugeSpec.find(ini, image, slot[0], tail(slot));
            if (spec != null && i == 3 && spec.max - spec.min > 100) {
                // the INI's ±100° timing gauge: show the range an engine runs in
                spec = spec.withRange(-10, 50);
            }
            ArcGauge gauge = new ArcGauge(spec);
            gauges.add(gauge);
            gaugeRow.add(gauge);
            if (spec == null) {
                continue;
            }
            data.want(spec.channel);
            rows.add(spec);
            if (i < TRACE_LABELS.length) {
                String label = TRACE_LABELS[i];
                if (i == 2 && spec.units.toUpperCase(java.util.Locale.ROOT).contains("AFR")) {
                    label = "AFR";
                }
                if (!spec.units.isEmpty() && i != 0 && i != 2) {
                    label = label + " " + spec.units;
                }
                traces.add(new GraphLog.Trace(spec.channel, label, TRACE_COLORS[i], spec.min, spec.max, spec.decimals));
            }
        }
        for (String[] slot : EXTRA_VALUES) {
            GaugeSpec spec = GaugeSpec.find(ini, image, slot[0], tail(slot));
            if (spec != null) {
                rows.add(spec);
            }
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
        for (ArcGauge g : gauges) {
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

    List<ArcGauge> gaugesForTests() {
        return gauges;
    }

    private static String[] tail(String[] a) {
        String[] out = new String[a.length - 1];
        System.arraycopy(a, 1, out, 0, out.length);
        return out;
    }
}
