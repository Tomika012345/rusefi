package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.UIContext;

import javax.swing.*;
import java.lang.reflect.Method;

/**
 * [tag:ve_autotune_overlay] Burn to flash for the overlay. A console that offers {@code UIContext.burnTune(Runnable)}
 * burns through Tuning as usual; the stock console has no such call, so the user is sent to Tuning's own Burn button.
 */
final class OverlayBurn {
    private OverlayBurn() {
    }

    static boolean burn(UIContext context, Runnable done) {
        try {
            Method m = UIContext.class.getMethod("burnTune", Runnable.class);
            Object started = m.invoke(context, done);
            return Boolean.TRUE.equals(started);
        } catch (ReflectiveOperationException | RuntimeException e) {
            JOptionPane.showMessageDialog(null,
                "The learned values are in the ECU's RAM and in Tuning's working tune.\n"
                    + "Burn them to flash with the Burn button of the Tuning tab.",
                "Burn to flash", JOptionPane.INFORMATION_MESSAGE);
            return false;
        }
    }
}
