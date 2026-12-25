package com.rusefi.ui.widgets.tune.autotune;

import com.opensr5.ini.VeAnalyzeFilter;

import javax.swing.*;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Public entry to the Mapping, Filters and Tuning settings tabs for the VE autotune pane. */
public final class SettingsTabsAccess {
    private final SettingsTabs.MappingTab mapping;
    private final SettingsTabs.FiltersTab filters;
    private final SettingsTabs.TuningSettingsTab tuning;

    public SettingsTabsAccess(Consumer<AutotuneSettings> applySettings, Consumer<Roles> applyRoles) {
        mapping = new SettingsTabs.MappingTab(applyRoles);
        filters = new SettingsTabs.FiltersTab(applySettings);
        tuning = new SettingsTabs.TuningSettingsTab(applySettings);
    }

    public JComponent mapping() {
        return mapping;
    }

    public JComponent filters() {
        return filters;
    }

    public JComponent tuning() {
        return tuning;
    }

    /** Where the INI's VeAnalyze filter rows go */
    public JPanel iniPanel() {
        return filters.iniPanel();
    }

    public void load(AutotuneSettings settings, Roles roles, Set<String> channels) {
        mapping.load(roles, channels);
        filters.load(settings, roles, channels);
        tuning.load(settings);
    }

    public void writeFiltersForTests(AutotuneSettings s) {
        filters.writeForTests(s);
    }

    /** Mixture limits in AFR (true) or lambda (false), as the tune shows mixture. */
    public void setAfrDisplay(boolean afr) {
        filters.setAfrDisplay(afr);
    }

    public void live(Map<String, Double> frame) {
        mapping.live(frame);
    }

    public static JSpinner iniFilterRow(JPanel panel, VeAnalyzeFilter f, JLabel state) {
        return SettingsTabs.iniFilterRow(panel, f, state);
    }
}
