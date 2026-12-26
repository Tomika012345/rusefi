package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.UIContext;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * Opens the VE autotune page in simulator demo mode, runs VE learning and the delay tuner for a while and
 * saves screenshots of the page and its windows. Run with a display (e.g. Xvfb): args = output folder,
 * simulated ticks.
 */
public class VeAutotuneDemoScreenshot {
    public static void main(String[] args) throws Exception {
        File out = new File(args.length > 0 ? args[0] : "/tmp");
        int ticks = args.length > 1 ? Integer.parseInt(args[1]) : 3000;
        final VeAutotunePane[] pane = new VeAutotunePane[1];
        final JFrame[] frame = new JFrame[1];
        SwingUtilities.invokeAndWait(() -> {
            com.rusefi.ui.basic.UiHelper.configureLaf(Boolean.getBoolean("dark"));
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            pane[0] = new VeAutotunePane(context);
            frame[0] = new JFrame("VE Autotune");
            frame[0].setContentPane(pane[0]);
            frame[0].setSize(1500, 1000);
            frame[0].setVisible(true);
        });
        Thread.sleep(500);
        SwingUtilities.invokeAndWait(() -> {
            find(pane[0], JToggleButton.class, "Simulator").doClick();
            find(pane[0], JToggleButton.class, "Start tuning").doClick();
            find(pane[0], JButton.class, "Lambda delay…").doClick();
        });
        Thread.sleep(500);
        Window delay = window("Lambda delay");
        SwingUtilities.invokeAndWait(() -> find(delay, JToggleButton.class, "Start delay tuner").doClick());
        for (int i = 0; i < ticks; i++) {
            SwingUtilities.invokeAndWait(pane[0]::tick);
            if (i % 200 == 0) {
                Thread.sleep(60);
            }
        }
        SwingUtilities.invokeAndWait(() -> delay.setVisible(false));
        Thread.sleep(400);
        shot(frame[0], new File(out, "autotune_live.png"));
        SwingUtilities.invokeAndWait(() -> pane[0].highlightGroup(com.rusefi.ui.widgets.tune.autotune.VeLearner.Status.LEARNING));
        Thread.sleep(300);
        shot(frame[0], new File(out, "autotune_highlight.png"));
        SwingUtilities.invokeAndWait(() -> pane[0].highlightGroup(null));
        SwingUtilities.invokeAndWait(() -> delay.setVisible(true));
        Thread.sleep(400);
        JTabbedPane methods = find(delay, JTabbedPane.class, null);
        String[] names = {"delay_presets", "delay_calculator"};
        SwingUtilities.invokeAndWait(() -> methods.setSelectedIndex(2));
        Thread.sleep(400);
        shot(delay, new File(out, "delay_tuner.png"));
        for (int i = 0; i < 2; i++) {
            int index = i;
            SwingUtilities.invokeAndWait(() -> methods.setSelectedIndex(index));
            Thread.sleep(400);
            shot(delay, new File(out, names[i] + ".png"));
        }
        SwingUtilities.invokeAndWait(() -> delay.setVisible(false));
        String[][] windows = {{"Autofill…", "Autofill", "autofill"}, {"Filters…", "Filters", "filters"},
            {"Tuning settings…", "Tuning settings", "settings"}, {"Log…", "Log", "log"}};
        for (String[] w : windows) {
            SwingUtilities.invokeAndWait(() -> find(pane[0], JButton.class, w[0]).doClick());
            Thread.sleep(400);
            Window opened = window(w[1]);
            shot(opened, new File(out, "autotune_" + w[2] + ".png"));
            if (w[2].equals("settings")) {
                SwingUtilities.invokeAndWait(() -> pane[0].settingsWindowTabsForTests().setSelectedIndex(1));
                Thread.sleep(300);
                shot(opened, new File(out, "autotune_settings_mapping.png"));
                SwingUtilities.invokeAndWait(() -> pane[0].settingsWindowTabsForTests().setSelectedIndex(0));
            }
            SwingUtilities.invokeAndWait(() -> opened.setVisible(false));
        }
        // the Autofill button counts down while auto-update runs
        SwingUtilities.invokeAndWait(() -> pane[0].setAutofillAutoUpdate(
            new com.rusefi.ui.widgets.tune.autotune.Autofill.Options(), true, 120));
        Thread.sleep(2500);
        shot(frame[0], new File(out, "autotune_autoupdate.png"));
        // every coverage risk listed, then the graph hidden
        SwingUtilities.invokeAndWait(() -> {
            java.util.List<Component> items = pane[0].riskItemsForTests();
            ((AbstractButton) items.get(items.size() - 1)).doClick();
        });
        Thread.sleep(400);
        shot(frame[0], new File(out, "autotune_risks.png"));
        SwingUtilities.invokeAndWait(() -> pane[0].chartToggleForTests().doClick());
        Thread.sleep(400);
        shot(frame[0], new File(out, "autotune_graph_hidden.png"));
        SwingUtilities.invokeAndWait(() -> pane[0].chartToggleForTests().doClick());
        System.exit(0);
    }

    private static Window window(String titlePart) {
        for (Window w : Window.getWindows()) {
            if (w.isVisible() && w instanceof Dialog && ((Dialog) w).getTitle().contains(titlePart)) {
                return w;
            }
        }
        throw new IllegalStateException("no window " + titlePart);
    }

    static void shot(Window w, File file) throws Exception {
        Rectangle[] bounds = new Rectangle[1];
        SwingUtilities.invokeAndWait(() -> bounds[0] = w.getBounds());
        BufferedImage img = new Robot().createScreenCapture(bounds[0]);
        ImageIO.write(img, "png", file);
    }

    @SuppressWarnings("unchecked")
    static <T extends Component> T find(Container c, Class<T> type, String text) {
        for (Component k : c.getComponents()) {
            if (type.isInstance(k) && (text == null || (k instanceof AbstractButton && (text.equals(((AbstractButton) k).getText())
                || text.equals("Log…") && ((AbstractButton) k).getText().startsWith("Log"))))) {
                return (T) k;
            }
            if (k instanceof Container) {
                T t = find((Container) k, type, text);
                if (t != null) {
                    return t;
                }
            }
        }
        return null;
    }
}
