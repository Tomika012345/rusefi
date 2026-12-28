package com.rusefi.ui.widgets.tune;

import java.awt.Color;

/**
 * [tag:ve_autotune_overlay] The table value colours for the overlay's autotune views. The stock console keeps
 * {@link CalibrationColorPalette} package-private; this class lives in its package and passes the calls on.
 */
public final class AutotuneColorBridge {
    private AutotuneColorBridge() {
    }

    public static Color background(double value, double minimum, double maximum) {
        return CalibrationColorPalette.background(value, minimum, maximum);
    }

    public static Color foreground(Color background) {
        return CalibrationColorPalette.foreground(background);
    }
}
