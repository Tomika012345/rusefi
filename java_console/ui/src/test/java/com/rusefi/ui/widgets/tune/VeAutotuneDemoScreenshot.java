package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.UIContext;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * Opens the VE autotune tab in simulator demo mode, drives it for a while and saves screenshots of
 * each tab. Run with a display (e.g. Xvfb): args = output folder, simulated ticks.
 */
public class VeAutotuneDemoScreenshot {
    public static void main(String[] args) throws Exception {
        File out = new File(args.length > 0 ? args[0] : "/tmp");
        int ticks = args.length > 1 ? Integer.parseInt(args[1]) : 3000;
        final VeAutotunePane[] pane = new VeAutotunePane[1];
        final JFrame[] frame = new JFrame[1];
        SwingUtilities.invokeAndWait(() -> {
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
            JToggleButton demo = find(pane[0], JToggleButton.class, "Simulator");
            demo.doClick();
            JToggleButton start = find(pane[0], JToggleButton.class, "Start tuning");
            start.doClick();
            if (args.length > 2 && args[2].equals("delay")) {
                java.util.List<JComboBox> boxes = new java.util.ArrayList<>();
                collect(pane[0], boxes);
                for (JComboBox b : boxes) {
                    for (int i = 0; i < b.getItemCount(); i++) {
                        if ("Both".equals(String.valueOf(b.getItemAt(i)))) {
                            b.setSelectedIndex(i);
                        }
                    }
                }
            }
        });
        for (int i = 0; i < ticks; i++) {
            SwingUtilities.invokeAndWait(pane[0]::tick);
            if (i % 200 == 0) {
                Thread.sleep(120);
            }
        }
        Thread.sleep(300);
        shot(frame[0], new File(out, "autotune_live.png"));
        if (args.length > 2 && args[2].equals("delay")) {
            SwingUtilities.invokeAndWait(() -> {
                java.util.List<JComboBox> boxes = new java.util.ArrayList<>();
                collect(pane[0], boxes);
                for (JComboBox b : boxes) {
                    for (int i = 0; i < b.getItemCount(); i++) {
                        if (String.valueOf(b.getItemAt(i)).startsWith("Lambda delay (ms)")) {
                            b.setSelectedIndex(i);
                        }
                    }
                }
                JButton build = find(pane[0], JButton.class, "Build");
                build.doClick();
            });
            Thread.sleep(300);
            shot(frame[0], new File(out, "autotune_delay.png"));
            System.exit(0);
        }
        JTabbedPane tabs = find(pane[0], JTabbedPane.class, null);
        String[] names = {"mapping", "filters", "settings", "log"};
        for (int i = 1; i < tabs.getTabCount(); i++) {
            int idx = i;
            SwingUtilities.invokeAndWait(() -> tabs.setSelectedIndex(idx));
            Thread.sleep(300);
            shot(frame[0], new File(out, "autotune_" + names[i - 1] + ".png"));
        }
        System.exit(0);
    }

    static void shot(JFrame f, File file) throws Exception {
        BufferedImage img = new BufferedImage(f.getContentPane().getWidth(), f.getContentPane().getHeight(), BufferedImage.TYPE_INT_RGB);
        SwingUtilities.invokeAndWait(() -> f.getContentPane().paint(img.getGraphics()));
        ImageIO.write(img, "png", file);
    }

    static void collect(Container c, java.util.List<JComboBox> out) {
        for (Component k : c.getComponents()) {
            if (k instanceof JComboBox) {
                out.add((JComboBox) k);
            }
            if (k instanceof Container) {
                collect((Container) k, out);
            }
        }
    }

    @SuppressWarnings("unchecked")
    static <T extends Component> T find(Container c, Class<T> type, String text) {
        for (Component k : c.getComponents()) {
            if (type.isInstance(k) && (text == null || (k instanceof AbstractButton && text.equals(((AbstractButton) k).getText())))) {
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
