package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.IniField;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.plugins.ConsoleTabProvider;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.Optional;

/**
 * [tag:ve_autotune_overlay] The VE autotuner as an add-on tab of the stock console, found through
 * {@code META-INF/services/com.rusefi.ui.plugins.ConsoleTabProvider}. The host builds the VE table editor that the
 * Tuning page builds in the full fork, hands it to the autotuner, keeps it in step with Tuning's working tune and
 * sends hand edits back through {@link UIContext#applyTuneEdit}. Learned values go the same way.
 */
public final class VeAutotuneOverlayTab implements ConsoleTabProvider {
    static final String TITLE = "VE Autotune+";

    @Override
    public String getTitle() {
        return TITLE;
    }

    @Override
    public JComponent createTab(UIContext uiContext) {
        return new Host(uiContext);
    }

    /** The tab: the autotuner, with the VE table editor it needs. */
    static final class Host extends JPanel {
        private final UIContext context;
        private final VeAutotuneOverlayPane pane;
        private final JLabel waiting = new JLabel("Connect to the ECU or load a tune to use the VE autotuner",
            SwingConstants.CENTER);
        private final Timer timer;
        private AutotuneTableView view;
        private ConfigurationImage working;
        private ConfigurationImage lastSeen;
        private IniFileModel lastIni;
        private String[] lastIds;
        private ArrayIniField veField;
        private boolean pushing;

        Host(UIContext context) {
            super(new BorderLayout());
            this.context = context;
            this.pane = new VeAutotuneOverlayPane(context);
            add(waiting, BorderLayout.CENTER);
            timer = new Timer(250, e -> sync());
            timer.start();
        }

        /** Builds the editor when the INI or the autotuner's table changes; otherwise follows the tune in place. */
        private void sync() {
            IniFileModel ini = context.iniFileState.getIniFileModel();
            ConfigurationImage image = context.getCurrentConfigurationImage();
            if (ini == null || image == null) {
                showWaiting();
                return;
            }
            String[] ids = VeAutotuneOverlayPane.tableIds(pane, ini, image);
            if (ids[0] == null) {
                showWaiting();
                return;
            }
            if (view == null || ini != lastIni || !Arrays.equals(ids, lastIds)) {
                build(ini, image, ids);
            } else if (image != lastSeen && !pushing) {
                // Tuning's tune changed (an autotune write, a hand edit elsewhere, a load): show it in place
                lastSeen = image;
                copyInto(image, working);
                view.refreshValues();
            }
        }

        private void showWaiting() {
            if (waiting.getParent() != this) {
                removeAll();
                add(waiting, BorderLayout.CENTER);
                revalidate();
                repaint();
            }
        }

        private void build(IniFileModel ini, ConfigurationImage image, String[] ids) {
            lastIni = ini;
            lastIds = ids.clone();
            lastSeen = image;
            working = image.clone();
            TableModel table = TablePages.find(ini, ids[0]);
            Optional<IniField> field = table == null ? Optional.empty() : ini.findIniField(table.getZBinsConstant());
            veField = field.isPresent() && field.get() instanceof ArrayIniField ? (ArrayIniField) field.get() : null;
            JComponent content = null;
            view = null;
            if (table != null && veField != null) {
                view = new AutotuneTableView(table.getTitle(), false);
                view.displayTable(ini, table.getTableId(), working);
                view.setOnEdit(this::pushEdit);
                content = view.getContent();
            }
            pane.attachTables(ids, view, content, null, null, () -> SwingUtilities.invokeLater(() -> {
                lastIds = null;
                sync();
            }));
            removeAll();
            add(pane, BorderLayout.CENTER);
            revalidate();
            repaint();
        }

        /** A hand edit in the editor: the VE table's bytes go to Tuning's working tune. */
        private void pushEdit() {
            if (veField == null) {
                return;
            }
            int offset = veField.getOffset();
            int size = veField.getSize();
            byte[] cells = new byte[size];
            working.getByteBuffer(offset, size).get(cells);
            pushing = true;
            try {
                context.applyTuneEdit(img -> img.getByteBuffer(offset, size).put(cells));
            } finally {
                pushing = false;
            }
            lastSeen = context.getCurrentConfigurationImage();
        }

        private static void copyInto(ConfigurationImage from, ConfigurationImage to) {
            int n = Math.min(from.getSize(), to.getSize());
            byte[] bytes = new byte[n];
            from.getByteBuffer(0, n).get(bytes);
            to.getByteBuffer(0, n).put(bytes);
        }

        VeAutotuneOverlayPane paneForTests() {
            return pane;
        }

        AutotuneTableView viewForTests() {
            return view;
        }

        void syncForTests() {
            sync();
        }
    }
}
