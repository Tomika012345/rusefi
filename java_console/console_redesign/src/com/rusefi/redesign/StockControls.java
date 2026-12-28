package com.rusefi.redesign;

import javax.accessibility.AccessibleContext;
import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * [tag:console_redesign] The new window's Undo, Redo, Write and Burn are the stock Tuning tab's own buttons,
 * found by their accessible names in the classic console: a click runs the stock handler, and the button
 * follows the stock button's enabled state, so both windows always agree. The stock tab builds its toolbar
 * on first use (the first edit does that too); until then these stay disabled.
 */
final class StockControls {
    static final String UNDO = "Undo";
    static final String REDO = "Redo";
    static final String WRITE = "Write to ECU";
    static final String BURN = "Burn to ECU";

    private final Window own;
    private final List<Mirror> mirrors = new ArrayList<>();
    private final Timer timer;

    StockControls(Window own) {
        this.own = own;
        timer = new Timer(400, e -> sync());
    }

    FlatButton button(String label, String stockName, String tooltip) {
        FlatButton b = new FlatButton(label, tooltip);
        b.setEnabled(false);
        Mirror m = new Mirror(b, stockName, tooltip);
        mirrors.add(m);
        b.addActionListener(e -> {
            AbstractButton stock = find(stockName);
            if (stock != null && stock.isEnabled()) {
                stock.doClick();
            }
            sync();
        });
        return b;
    }

    void start() {
        timer.start();
        sync();
    }

    void stop() {
        timer.stop();
    }

    void sync() {
        for (Mirror m : mirrors) {
            AbstractButton stock = find(m.stockName);
            m.button.setEnabled(stock != null && stock.isEnabled());
            m.button.setToolTipText(stock == null ? m.tooltip + " (after the first edit)" : m.tooltip);
        }
    }

    /**
     * A stock button with this accessible name in a window other than the new one: a showing one first,
     * else one in a tab that is not selected.
     */
    private AbstractButton find(String name) {
        for (boolean showing : new boolean[]{true, false}) {
            for (Window w : Window.getWindows()) {
                if (w == own || !w.isDisplayable()) {
                    continue;
                }
                AbstractButton found = find(w, name, showing);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static AbstractButton find(Container c, String name, boolean showing) {
        for (Component child : c.getComponents()) {
            if (child instanceof AbstractButton && (!showing || child.isShowing())) {
                AccessibleContext ac = child.getAccessibleContext();
                String tip = ((AbstractButton) child).getToolTipText();
                // the stock tune controls' tooltips start with their name in bold
                if (ac != null && name.equals(ac.getAccessibleName()) && tip != null && tip.contains("<b>" + name + "</b>")) {
                    return (AbstractButton) child;
                }
            }
            if (child instanceof Container) {
                AbstractButton found = find((Container) child, name, showing);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static final class Mirror {
        final FlatButton button;
        final String stockName;
        final String tooltip;

        Mirror(FlatButton button, String stockName, String tooltip) {
            this.button = button;
            this.stockName = stockName;
            this.tooltip = tooltip;
        }
    }
}
