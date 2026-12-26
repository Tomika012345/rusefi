package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.opensr5.io.DataListener;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.tune.xml.Msq;
import com.rusefi.ui.TuningPane;
import com.rusefi.ui.UIContext;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Screenshots of the VE Autotune page in the Tuning tab: args = output folder. Needs a display (Xvfb). */
public class VeAutotunePageScreenshot {
    public static void main(String[] args) throws Exception, com.rusefi.ini.reader.IniParsingException {
        File out = new File(args[0]);
        IniFileModel model;
        try (InputStream is = VeAutotunePageScreenshot.class.getResourceAsStream("/26october.ini")) {
            RawIniFile content = IniFileReaderUtil.read(is, "26october.ini");
            model = IniFileReaderUtil.readIniFile(content, "26october.ini", new IniFileMetaInfoImpl(content));
        }
        File msqFile = new File(VeAutotunePageScreenshot.class.getResource("/26october.msq").toURI());
        ConfigurationImage ci = Msq.readTune(msqFile.getAbsolutePath()).asImage(model);
        JFrame[] frame = new JFrame[1];
        TuningPane[] tuning = new TuningPane[1];
        SwingUtilities.invokeAndWait(() -> {
            com.rusefi.ui.basic.UiHelper.configureLaf(Boolean.getBoolean("dark"));
            UIContext uiContext = new UIContext();
            uiContext.iniFileState.setIniFileModelForTest(model);
            AbstractIoStream stream = new AbstractIoStream() {
                @Override
                public void setInputListener(DataListener listener) {
                }

                @Override
                public IncomingDataBuffer getDataBuffer() {
                    return null;
                }

                @Override
                public void write(byte[] bytes) {
                }
            };
            uiContext.getLinkManager().setBinaryProtocolForTests(new BinaryProtocol(uiContext.getLinkManager(), stream) {
                @Override
                public ConfigurationImage getControllerConfiguration() {
                    return ci;
                }

                @Override
                public IniFileModel getIniFileNullable() {
                    return model;
                }
            });
            tuning[0] = new TuningPane(uiContext, null, new Node());
            frame[0] = new JFrame("Tuning");
            frame[0].setContentPane(tuning[0].getContent());
            frame[0].setSize(1600, 980);
            frame[0].setVisible(true);
        });
        Thread.sleep(800);
        SwingUtilities.invokeAndWait(() -> tuning[0].navigateToField(VeAutotunePage.KEY, "noSuchField"));
        Thread.sleep(1500);
        VeAutotunePane pane = find(frame[0].getContentPane(), VeAutotunePane.class);
        SwingUtilities.invokeAndWait(() -> {
            JTable table = pane.veViewForTests().getTableForTests();
            List<int[]> lockCells = new ArrayList<>();
            for (int r = 0; r < 4; r++) {
                for (int c = 0; c < 3; c++) {
                    lockCells.add(new int[]{r, c});
                }
            }
            pane.session.learner().setLocked(lockCells, true);
            table.changeSelection(9, 7, false, false);
            table.changeSelection(11, 10, false, true);
        });
        Thread.sleep(600);
        shot(frame[0], new File(out, "page_status_colours.png"));
        SwingUtilities.invokeAndWait(() -> {
            JTable table = pane.veViewForTests().getTableForTests();
            Rectangle cell = table.getCellRect(10, 8, true);
            JPopupMenu menu = pane.cellMenu(pane.selection());
            menu.show(table, cell.x + cell.width / 2, cell.y + cell.height / 2);
        });
        Thread.sleep(600);
        shot(frame[0], new File(out, "page_menu.png"));
        SwingUtilities.invokeAndWait(() -> MenuSelectionManager.defaultManager().clearSelectedPath());
        SwingUtilities.invokeAndWait(() -> {
            for (JComboBox<?> box : findAll(pane, JComboBox.class)) {
                for (int i = 0; i < box.getItemCount(); i++) {
                    if ("VE colours".equals(String.valueOf(box.getItemAt(i)))) {
                        box.setSelectedIndex(i);
                    }
                }
            }
        });
        Thread.sleep(600);
        shot(frame[0], new File(out, "page_ve_colours.png"));
        // the navigation with the autotune icon, then the page popped out into its own window
        shot(frame[0], new File(out, "page_nav.png"));
        SwingUtilities.invokeAndWait(() -> {
            for (JButton b : findAll(frame[0].getContentPane(), JButton.class)) {
                if ("Detach panel".equals(b.getAccessibleContext().getAccessibleName()) && b.isShowing()) {
                    b.doClick();
                    break;
                }
            }
        });
        Thread.sleep(1500);
        shot(frame[0], new File(out, "page_after_detach.png"));
        for (Window w : Window.getWindows()) {
            if (w.isVisible() && w != frame[0] && w.getWidth() > 600) {
                java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w.getWidth(), w.getHeight(),
                    java.awt.image.BufferedImage.TYPE_INT_RGB);
                SwingUtilities.invokeAndWait(() -> w.paint(img.getGraphics()));
                javax.imageio.ImageIO.write(img, "png", new File(out, "page_detached_window.png"));
            }
        }
        // the Filters window with the INI's filters in the list
        SwingUtilities.invokeAndWait(() -> {
            for (JButton b : findAll(pane, JButton.class)) {
                if ("Filters…".equals(b.getText())) {
                    b.doClick();
                }
            }
        });
        Thread.sleep(700);
        for (Window w : Window.getWindows()) {
            if (w.isVisible() && w instanceof Dialog && ((Dialog) w).getTitle().contains("Filters")) {
                java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w.getWidth(), w.getHeight(),
                    java.awt.image.BufferedImage.TYPE_INT_RGB);
                SwingUtilities.invokeAndWait(() -> w.paint(img.getGraphics()));
                javax.imageio.ImageIO.write(img, "png", new File(out, "page_filters.png"));
            }
        }
        System.exit(0);
    }

    private static <T> T find(Container root, Class<T> type) {
        List<T> all = findAll(root, type);
        return all.isEmpty() ? null : all.get(0);
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> findAll(Container root, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Component c : root.getComponents()) {
            if (type.isInstance(c)) {
                out.add((T) c);
            }
            if (c instanceof Container) {
                out.addAll(findAll((Container) c, type));
            }
        }
        return out;
    }

    private static void shot(JFrame frame, File file) throws Exception {
        Rectangle[] bounds = new Rectangle[1];
        SwingUtilities.invokeAndWait(() -> {
            JRootPane root = frame.getRootPane();
            Point p = root.getLocationOnScreen();
            bounds[0] = new Rectangle(p.x, p.y, root.getWidth(), root.getHeight());
        });
        BufferedImage img = new Robot().createScreenCapture(bounds[0]);
        ImageIO.write(img, "png", file);
    }
}
