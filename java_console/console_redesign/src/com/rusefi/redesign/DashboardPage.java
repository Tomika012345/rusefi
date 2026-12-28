package com.rusefi.redesign;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

/**
 * The Dashboard page: a grid of classic gauges filled from the navigation tree, and a side column with
 * status, live values and ECU messages.
 */
final class DashboardPage extends JPanel {
    /** The VALUES list: short title, then INI gauge names, preferred first. */
    private static final String[][] VALUES = {
        {"RPM", "RPMGauge"},
        {"MAP", "MAPGauge"},
        {"Lambda", "lambda1Gauge", "Lambda1Gauge", "selectedAfrLambda1Gauge", "afr1Gauge"},
        {"Ignition", "correctedIgnAdvGauge", "ignitionAdvanceGauge", "timingGauge"},
        {"Coolant", "CLTGauge"},
        {"Throttle", "TPSGauge"},
        {"Inj duty", "injectorDutyCycleGauge"},
        {"Battery", "VBattGauge"},
        {"Intake air", "IATGauge"},
        {"Oil pressure", "oilPressureGauge", "OilPressGauge"},
        {"Inj pulse", "actualLastInjectionGauge"},
        {"Trigger errors", "triggerErrorsCounterGauge"},
    };

    private final LiveData data;
    private final GaugeGrid grid;
    private final StatusGrid status;
    private final ValuesList values;
    private final MessagesList messages = new MessagesList();

    DashboardPage(LiveData data, Preferences prefs) {
        super(new BorderLayout());
        this.data = data;
        setBackground(Rd.BG);
        grid = new GaugeGrid(data, prefs);
        status = new StatusGrid(data);
        values = new ValuesList(data);
        add(grid, BorderLayout.CENTER);

        JPanel side = Rd.panel(new GridBagLayout());
        side.setBorder(Rd.line(0, 1, 0, 0));
        side.setPreferredSize(new Dimension(330, 400));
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
        statusScroll.setPreferredSize(new Dimension(330, 260));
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
        messagesScroll.setPreferredSize(new Dimension(330, 100));
        messagesScroll.setMinimumSize(new Dimension(200, 60));
        side.add(messagesScroll, c);
        add(side, BorderLayout.EAST);
    }

    void setModel(IniFileModel ini, ConfigurationImage image) {
        List<GaugeSpec> rows = new ArrayList<>();
        for (String[] slot : VALUES) {
            String[] names = new String[slot.length - 1];
            System.arraycopy(slot, 1, names, 0, names.length);
            GaugeSpec spec = GaugeSpec.find(ini, image, slot[0], names);
            if (spec != null) {
                rows.add(spec);
            }
        }
        values.setRows(rows);
        status.setModel(ini, image);
        grid.setModel(ini, image);
    }

    void setImage(ConfigurationImage image) {
        status.setImage(image);
    }

    void placeGauge(String name) {
        grid.place(name);
    }

    void refresh() {
        grid.refresh();
    }

    MessagesList messages() {
        return messages;
    }

    StatusGrid statusForTests() {
        return status;
    }

    GaugeGrid gridForTests() {
        return grid;
    }
}
