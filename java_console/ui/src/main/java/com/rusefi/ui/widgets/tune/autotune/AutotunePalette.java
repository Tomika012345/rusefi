package com.rusefi.ui.widgets.tune.autotune;

import javax.swing.*;
import java.awt.*;

/**
 * [tag:console_dark_mode] Theme colours for the VE autotune views' chrome: text, surfaces, borders and tracks.
 * Data colours (heat map, cell status, filter reasons, gauge zones) are fixed where they are defined and are
 * drawn on their own fills, so they read the same in every theme.
 */
public final class AutotunePalette {
    private AutotunePalette() {
    }

    public static Color text() {
        Color c = UIManager.getColor("Label.foreground");
        return c != null ? c : new Color(0x263238);
    }

    public static Color muted() {
        Color c = UIManager.getColor("Label.disabledForeground");
        return c != null ? c : new Color(0x78909c);
    }

    public static Color surface() {
        Color c = UIManager.getColor("TextField.background");
        return c != null ? c : new Color(0xfafafa);
    }

    public static Color border() {
        Color c = UIManager.getColor("Component.borderColor");
        return c != null ? c : new Color(0xcfd8dc);
    }

    /** Empty part of bars and arcs, and chart grid lines */
    public static Color track() {
        Color c = UIManager.getColor("ProgressBar.background");
        return c != null ? c : new Color(0xeceff1);
    }
}
