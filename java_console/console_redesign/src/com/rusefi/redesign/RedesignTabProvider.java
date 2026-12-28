package com.rusefi.redesign;

import com.rusefi.ui.UIContext;
import com.rusefi.ui.plugins.ConsoleTabProvider;

import javax.swing.*;
import java.awt.*;

/**
 * [tag:console_redesign] Entry point: the stock console loads this add-on tab once it is connected, and the tab
 * opens the redesigned window on the same connection. The tab stays in the classic console to reopen it.
 */
public final class RedesignTabProvider implements ConsoleTabProvider {
    static final String TAB_TITLE = "New UI";
    private static RedesignFrame open;

    @Override
    public String getTitle() {
        return TAB_TITLE;
    }

    @Override
    public JComponent createTab(UIContext context) {
        JPanel tab = new JPanel(new GridBagLayout());
        JButton button = new JButton("Open the new window");
        button.addActionListener(e -> show(context, SwingUtilities.getWindowAncestor(tab)));
        JPanel inner = new JPanel(new GridLayout(0, 1, 0, 8));
        inner.setOpaque(false);
        JLabel note = new JLabel("The redesigned window runs on this console's connection and tune.");
        note.setHorizontalAlignment(SwingConstants.CENTER);
        inner.add(note);
        JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER));
        row.setOpaque(false);
        row.add(button);
        inner.add(row);
        tab.add(inner);
        // open once the tab is in the classic window, so Window → Classic console can bring that window back
        SwingUtilities.invokeLater(() -> show(context, SwingUtilities.getWindowAncestor(tab)));
        return tab;
    }

    static void show(UIContext context, Window classic) {
        if (open == null || !open.isDisplayable()) {
            open = new RedesignFrame(context, classic);
            open.setLocationRelativeTo(classic);
        }
        open.setVisible(true);
        open.toFront();
    }
}
