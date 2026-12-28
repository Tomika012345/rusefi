package com.rusefi.redesign;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.GaugeModel;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ui.widgets.GaugeScale;
import com.opensr5.ini.TsStringFunction;

/** One gauge as the redesigned window shows it, resolved from the INI's gauge definition. */
final class GaugeSpec {
    final String name;
    final String channel;
    final String title;
    final String shortTitle;
    final String units;
    final double min;
    final double max;
    final double lowDanger;
    final double lowWarning;
    final double highWarning;
    final double highDanger;
    final int decimals;

    GaugeSpec(String name, String channel, String title, String shortTitle, String units, double min, double max,
              double lowDanger, double lowWarning, double highWarning, double highDanger, int decimals) {
        this.name = name;
        this.channel = channel;
        this.title = title;
        this.shortTitle = shortTitle;
        this.units = units;
        this.min = min;
        this.max = max > min ? max : min + 1;
        // INI gauges often repeat min/max as their limits ("10,20, 10,20, 10,20"); limits out of order mean none
        boolean ordered = lowDanger <= lowWarning && lowWarning <= highWarning && highWarning <= highDanger;
        this.lowDanger = ordered ? lowDanger : min;
        this.lowWarning = ordered ? lowWarning : min;
        this.highWarning = ordered ? highWarning : this.max;
        this.highDanger = ordered ? highDanger : this.max;
        this.decimals = decimals;
    }

    /** The first of the named gauges the INI defines, or null. */
    static GaugeSpec find(IniFileModel ini, ConfigurationImage image, String shortTitle, String... names) {
        if (ini == null) {
            return null;
        }
        for (String n : names) {
            GaugeModel model = ini.getGauge(n);
            if (model != null) {
                return of(model, ini, image, shortTitle);
            }
        }
        return null;
    }

    static GaugeSpec of(GaugeModel model, IniFileModel ini, ConfigurationImage image, String shortTitle) {
        GaugeScale scale = GaugeScale.fromIni(model, ini, image);
        String title = resolveText(model.getTitle(), model.getTitleValue().isExpression(), ini, image, model.getName());
        String units = resolveText(model.getUnits(), model.getUnitsValue().isExpression(), ini, image, "");
        return new GaugeSpec(model.getName(), model.getChannel(), title, shortTitle == null ? title : shortTitle, shortUnits(units),
            scale.getMin(), scale.getMax(), scale.getLowDanger(), scale.getLowWarning(), scale.getHighWarning(),
            scale.getHighDanger(), scale.getValueDecimals());
    }

    /** Spelled-out INI units in the design's short form. */
    static String shortUnits(String units) {
        switch (units.trim()) {
            case "degrees":
            case "deg":
                return "°";
            case "C":
                return "°C";
            case "F":
                return "°F";
            case "mSec":
                return "ms";
            default:
                return units.trim();
        }
    }

    private static String resolveText(String raw, boolean expression, IniFileModel ini, ConfigurationImage image,
                                      String fallback) {
        if (raw == null) {
            return fallback;
        }
        if (!expression) {
            return raw;
        }
        String resolved = null;
        if (TsStringFunction.containsStringFunction(raw)) {
            try {
                resolved = TsStringFunction.resolve(raw, ini, image, null);
            } catch (RuntimeException ignored) {
                resolved = null;
            }
        }
        if (resolved == null || resolved.trim().isEmpty()) {
            // a plain title the INI reader took for an expression reads as written; INI syntax never shows
            return raw.contains("{") || raw.contains("(") ? fallback : raw;
        }
        return resolved;
    }

    /** The same gauge over another scale range, for a gauge whose INI range is far wider than its use. */
    GaugeSpec withRange(double newMin, double newMax) {
        return new GaugeSpec(name, channel, title, shortTitle, units, newMin, newMax, lowDanger, lowWarning,
            highWarning, highDanger, decimals);
    }

    /** Whether a value sits in a warning or danger zone: 0 normal, 1 warning, 2 danger. */
    int zone(double value) {
        if (Double.isNaN(value)) {
            return 0;
        }
        if (value <= lowDanger && lowDanger > min || value >= highDanger && highDanger < max) {
            return 2;
        }
        if (value <= lowWarning && lowWarning > min || value >= highWarning && highWarning < max) {
            return 1;
        }
        return 0;
    }
}
