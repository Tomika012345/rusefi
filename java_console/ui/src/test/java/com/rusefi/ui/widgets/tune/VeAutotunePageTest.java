package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.SubMenuModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.border.CompoundBorder;
import javax.swing.tree.DefaultMutableTreeNode;
import java.awt.*;
import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** [tag:ve_autotune_page] The autotuner as a Tuning page, on Tuning's own table editor. */
class VeAutotunePageTest {
    private static IniFileModel ini() throws Throwable {
        String text = "signature = \"test\"\n[Constants]\npage = 1\n"
            + "rpmBins = array, U08, 0, [2], \"\", 1, 0, 0, 255, 0\n"
            + "loadBins = array, U08, 2, [2], \"\", 1, 0, 0, 255, 0\n"
            + "ve = array, U08, 4, [2x2], \"\", 1, 0, 0, 200, 0\n"
            + "lambda = array, U08, 8, [2x2], \"\", 0.01, 0, 0, 2, 2\n"
            + "[Menu]\nmenu = \"Fuel\"\n"
            + "subMenu = veTbl, \"VE\"\n"
            + "subMenu = lambdaTbl, \"Target\"\n"
            + "[TableEditor]\n" + table("ve") + table("lambda")
            + "[VeAnalyze]\nveAnalyzeMap = veTbl, lambdaTbl, afr1, ego1, { 1 }\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(13);
        when(meta.getSignature()).thenReturn("test");
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", meta);
    }

    private static String table(String name) {
        return "table = " + name + "Tbl, map, \"" + name + "\", 1\nxBins = rpmBins, rpm\nyBins = loadBins, load"
            + "\nzBins = " + name + "\n";
    }

    private static ConfigurationImage image() {
        // rpm 10 20, load 30 50, VE [load30: 60 70][load50: 80 90], lambda 1.00
        return new ConfigurationImage(new byte[]{10, 20, 30, 50, 60, 70, 80, 90, 100, 100, 100, 100, 0},
            ByteOrder.LITTLE_ENDIAN);
    }

    /** Two cylinders on two banks, a VE table per bank: front (wideband 1) and rear (wideband 2). */
    private static IniFileModel twinIni(int bank1, int bank2) throws Throwable {
        String text = "signature = \"twin\"\n[Constants]\npage = 1\n"
            + "rpmBins = array, U08, 0, [2], \"\", 50, 0, 0, 12000, 0\n"
            + "loadBins = array, U08, 2, [2], \"\", 1, 0, 0, 255, 0\n"
            + "ve = array, U08, 4, [2x2], \"\", 1, 0, 0, 200, 0\n"
            + "ve2 = array, U08, 8, [2x2], \"\", 1, 0, 0, 200, 0\n"
            + "lambda = array, U08, 12, [2x2], \"\", 0.01, 0, 0, 2, 2\n"
            + "cylindersCount = scalar, U08, 16, \"\", 1, 0, 0, 12, 0\n"
            + "cylinderBankSelect1 = scalar, U08, 17, \"\", 1, 0, 1, 2, 0\n"
            + "cylinderBankSelect2 = scalar, U08, 18, \"\", 1, 0, 1, 2, 0\n"
            + "[Menu]\nmenu = \"Fuel\"\n"
            + "subMenu = veTbl, \"Front VE\"\n"
            + "subMenu = ve2Tbl, \"Rear VE\"\n"
            + "subMenu = lambdaTbl, \"Target\"\n"
            + "[TableEditor]\n"
            + "table = veTbl, map, \"Front VE Table\", 1\nxBins = rpmBins, rpm\nyBins = loadBins, load\nzBins = ve\n"
            + "table = ve2Tbl, map2, \"Rear VE Table\", 1\nxBins = rpmBins, rpm\nyBins = loadBins, load\nzBins = ve2\n"
            + table("lambda")
            + "[VeAnalyze]\n"
            + "veAnalyzeMap = veTbl, lambdaTbl, lam1, ego1, { 1 }\n"
            + "veAnalyzeMap = ve2Tbl, lambdaTbl, lam2, ego2, { 1 }\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(20);
        when(meta.getSignature()).thenReturn("twin");
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", meta);
    }

    private static ConfigurationImage twinImage(int bank1, int bank2) {
        // rpm 500 1000, load 30 50, both VE tables 80, lambda 1.00, 2 cylinders on the given banks
        return new ConfigurationImage(new byte[]{10, 20, 30, 50, 80, 80, 80, 80, 80, 80, 80, 80,
            100, 100, 100, 100, 2, (byte) bank1, (byte) bank2, 0}, ByteOrder.LITTLE_ENDIAN);
    }

    @Test
    void frontAndRearCylindersLearnEachFromItsOwnWideband() throws Throwable {
        IniFileModel ini = twinIni(1, 2);
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(twinImage(1, 2));
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.tick();
            java.util.List<VeAutotunePane.Cylinder> cyl = pane.cylindersForTests();
            assertEquals(2, cyl.size(), "front / rear mode");
            assertEquals("Front", cyl.get(0).name);
            assertEquals(1, cyl.get(0).bank);
            assertEquals("veTbl", cyl.get(0).map.getTableName());
            assertEquals("Rear", cyl.get(1).name);
            assertEquals("ve2Tbl", cyl.get(1).map.getTableName());

            double[] clock = {0};
            pane.setClockForTests(() -> clock[0]);
            // Rough-in corrects both ways (Safe start only adds fuel)
            for (JComboBox<?> box : comboBoxes(pane)) {
                if (box.getItemCount() > 0 && box.getItemAt(0) instanceof com.rusefi.ui.widgets.tune.autotune.AutotuneSettings.Preset) {
                    box.setSelectedItem(com.rusefi.ui.widgets.tune.autotune.AutotuneSettings.Preset.ROUGH_IN);
                }
            }
            pane.startTuningForTests();
            // the front runs 10 % lean, the rear 10 % rich, steady at 750 rpm / 40 kPa
            for (int i = 0; i < 400; i++) {
                clock[0] += 0.05;
                java.util.Map<String, Double> frame = new java.util.HashMap<>();
                frame.put("rpm", 750.0);
                frame.put("load", 40.0);
                frame.put("lam1", 1.10);
                frame.put("lam2", 0.90);
                frame.put("ego1", 100.0);
                frame.put("ego2", 100.0);
                pane.feedForTests(frame);
            }
            // each table learned from its own wideband (writes reach the tune through Tuning, not in this test)
            double front = cyl.get(0).session.learner().value(0, 0), rear = cyl.get(1).session.learner().value(0, 0);
            assertTrue(front > 80, "the lean front gets more fuel: " + front);
            assertTrue(rear < 80, "the rich rear gets less: " + rear);
            assertEquals(1.10, cyl.get(0).session.lastFactor(), 1e-9);
            assertEquals(0.90, cyl.get(1).session.lastFactor(), 1e-9);

            // switching shows the rear; each keeps its own progress
            double frontHits = cyl.get(0).session.learner().hitSum(0, 0) + cyl.get(0).session.learner().hitSum(1, 1);
            pane.showCylinderForTests(1);
            assertSame(cyl.get(1).session, pane.session);
            pane.showCylinderForTests(0);
            assertSame(cyl.get(0).session, pane.session);
            assertEquals(frontHits, cyl.get(0).session.learner().hitSum(0, 0) + cyl.get(0).session.learner().hitSum(1, 1), 1e-9);
        });
    }

    private static java.util.List<JComboBox<?>> comboBoxes(Container c) {
        java.util.List<JComboBox<?>> out = new java.util.ArrayList<>();
        for (Component k : c.getComponents()) {
            if (k instanceof JComboBox) {
                out.add((JComboBox<?>) k);
            }
            if (k instanceof Container) {
                out.addAll(comboBoxes((Container) k));
            }
        }
        return out;
    }

    @Test
    void bothCylindersOnOneBankStayOneTable() throws Throwable {
        IniFileModel ini = twinIni(1, 1);
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(twinImage(1, 1));
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.tick();
            assertTrue(pane.cylindersForTests().isEmpty(), "not front / rear: both cylinders read one wideband");
            assertNotNull(pane.session);
        });
    }

    @Test
    void menuPutsTheAutotunerRightAfterThePageWithTheVeTable() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            SettingsMenuTree tree = new SettingsMenuTree(() -> ini, null, VeAutotunePage::addToMenu);
            DefaultMutableTreeNode fuel = (DefaultMutableTreeNode) tree.getRoot().getChildAt(0);
            assertEquals(3, fuel.getChildCount());
            assertEquals("veTbl", key(fuel, 0));
            assertEquals(VeAutotunePage.KEY, key(fuel, 1));
            assertEquals("lambdaTbl", key(fuel, 2));
            VeAutotunePage.addToMenu(tree.getRoot(), ini);
            assertEquals(3, fuel.getChildCount(), "added once");
        });
    }

    private static String key(DefaultMutableTreeNode parent, int index) {
        return ((SubMenuModel) ((DefaultMutableTreeNode) parent.getChildAt(index)).getUserObject()).getKey();
    }

    @Test
    void pageShowsTheTableEditorAndAutotuneWritesKeepTheSelection() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(image());
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.tick();
            assertNotNull(pane.session);

            CalibrationDialogWidget widget = new CalibrationDialogWidget(context);
            widget.setAutotunePage(() -> pane);
            widget.update(VeAutotunePage.KEY, ini, image());
            assertTrue(SwingUtilities.isDescendingFrom(pane, widget.getContentPane()), "shown in the plot area");
            TuningTableView view = pane.veViewForTests();
            assertNotNull(view, "Tuning's table editor shows the VE table");
            JTable table = view.getTableForTests();
            assertEquals("90", table.getValueAt(0, 2).toString(), "high load on top, as on the VE page");

            // the top-right cell is load 50 / rpm 20: stored row 1, column 1
            table.changeSelection(0, 2, false, false);
            table.changeSelection(1, 2, false, true);
            List<int[]> selected = view.getSelectedStoredCells();
            assertEquals(2, selected.size());
            assertArrayEquals(new int[]{1, 1}, selected.get(0));
            assertArrayEquals(new int[]{0, 1}, selected.get(1));

            // what an autotune write does: Tuning redraws the page from the edited tune
            ConfigurationImage written = image();
            written.getContent()[7] = 95;
            widget.update(VeAutotunePage.KEY, ini, written);
            assertSame(table, pane.veViewForTests().getTableForTests(), "refreshed in place, not rebuilt");
            assertEquals("95", table.getValueAt(0, 2).toString());
            assertEquals(2, view.getSelectedStoredCells().size(), "the selection stays");
            assertEquals(95, widget.getWorkingImage().getContent()[7]);
        });
    }

    @Test
    void rightClickMenuLocksCellsAndTheEditorMarksThem() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(image());
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.tick();
            CalibrationDialogWidget widget = new CalibrationDialogWidget(context);
            widget.setAutotunePage(() -> pane);
            widget.update(VeAutotunePage.KEY, ini, image());
            JTable table = pane.veViewForTests().getTableForTests();

            List<int[]> cell = Collections.singletonList(new int[]{1, 1});
            JPopupMenu menu = pane.cellMenu(cell);
            JMenuItem lock = (JMenuItem) menu.getComponent(0);
            assertEquals("Lock cell", lock.getText());
            assertTrue(lock.isEnabled());
            assertFalse(((JMenuItem) menu.getComponent(1)).isEnabled(), "nothing to unlock yet");
            lock.doClick();
            assertTrue(pane.session.learner().isLocked(1, 1));

            JComponent locked = (JComponent) table.prepareRenderer(table.getCellRenderer(0, 2), 0, 2);
            assertTrue(locked.getBorder() instanceof CompoundBorder, "padlock and frame drawn over the cell");
            assertNotNull(locked.getToolTipText(), "the cell's statistics");

            JPopupMenu again = pane.cellMenu(cell);
            assertFalse(((JMenuItem) again.getComponent(0)).isEnabled());
            ((JMenuItem) again.getComponent(1)).doClick();
            assertFalse(pane.session.learner().isLocked(1, 1));
        });
    }

    @Test
    void pageHasNoLambdaDelayControlsOnlyItsButton() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(image());
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.tick();
            java.util.List<String> texts = new java.util.ArrayList<>();
            collectTexts(pane, texts);
            assertTrue(texts.contains("Lambda delay"), texts.toString());
            for (String t : new String[]{"Autofill", "Filters", "Tuning settings", "Log"}) {
                assertTrue(texts.contains(t), t);
            }
            for (String t : texts) {
                if (!t.equals("Lambda delay")) {
                    assertFalse(t.toLowerCase(java.util.Locale.ROOT).contains("delay"), "on the page: " + t);
                }
            }
            assertFalse(containsTabs(pane), "windows instead of tabs");
        });
    }

    private static void collectTexts(Container c, java.util.List<String> out) {
        for (Component k : c.getComponents()) {
            if (k instanceof AbstractButton) {
                out.add(((AbstractButton) k).getText());
            } else if (k instanceof JLabel) {
                out.add(((JLabel) k).getText());
            } else if (k instanceof JComboBox) {
                JComboBox<?> box = (JComboBox<?>) k;
                for (int i = 0; i < box.getItemCount(); i++) {
                    out.add(String.valueOf(box.getItemAt(i)));
                }
            }
            if (k instanceof Container) {
                collectTexts((Container) k, out);
            }
        }
    }

    private static boolean containsTabs(Container c) {
        for (Component k : c.getComponents()) {
            if (k instanceof JTabbedPane || (k instanceof Container && containsTabs((Container) k))) {
                return true;
            }
        }
        return false;
    }

    @Test
    void lockToolsSitWithTheTableToolsAndTheSidePanelIsTrimmed() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(image());
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.tick();
            CalibrationDialogWidget widget = new CalibrationDialogWidget(context);
            widget.setAutotunePage(() -> pane);
            widget.update(VeAutotunePage.KEY, ini, image());
            TuningTableView view = pane.veViewForTests();

            java.util.List<String> toolbar = new java.util.ArrayList<>();
            collectTexts(view.getContent(), toolbar);
            assertTrue(toolbar.containsAll(java.util.Arrays.asList("Smooth", "Lock", "Unlock", "Lock tuned")), toolbar.toString());

            java.util.List<String> page = new java.util.ArrayList<>();
            collectTexts(pane, page);
            for (String gone : new String[]{"Undo last minute", "Undo last", "Smooth selection…", "Stats", "Selection",
                "VE table", "Target λ / AFR", "Autotune status", "By status", "Tuning colours", "Mapping…"}) {
                assertFalse(page.contains(gone), gone);
            }

            JTable table = view.getTableForTests();
            table.changeSelection(0, 2, false, false);
            button(view.getContent(), "Lock").doClick();
            assertTrue(pane.session.learner().isLocked(1, 1));
            button(view.getContent(), "Unlock").doClick();
            assertFalse(pane.session.learner().isLocked(1, 1));
        });
    }

    @Test
    void mixtureFollowsTheTunesAfrOrLambdaChoice() throws Throwable {
        // the same tune with useLambdaOnInterface: AFR (0) at byte 12
        String text = "signature = \"test\"\n[Constants]\npage = 1\n"
            + "rpmBins = array, U08, 0, [2], \"\", 1, 0, 0, 255, 0\n"
            + "loadBins = array, U08, 2, [2], \"\", 1, 0, 0, 255, 0\n"
            + "ve = array, U08, 4, [2x2], \"\", 1, 0, 0, 200, 0\n"
            + "lambda = array, U08, 8, [2x2], \"\", 0.01, 0, 0, 2, 2\n"
            + "useLambdaOnInterface = bits, U08, 12, [2:2], \"AFR\", \"Lambda\"\n"
            + "[TableEditor]\n" + table("ve") + table("lambda")
            + "[VeAnalyze]\nveAnalyzeMap = veTbl, lambdaTbl, afr1, ego1, { 1 }\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(13);
        when(meta.getSignature()).thenReturn("test");
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", meta);
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(image());
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.tick();
            assertTrue(pane.chartForTests().mixtureReadoutForTests().startsWith("AFR"), pane.chartForTests().mixtureReadoutForTests());
            ConfigurationImage lambda = image();
            lambda.getContent()[12] = 4;
            context.fireConfigImageChanged(lambda);
            pane.resetMixtureUnitCheckForTests();
            pane.tick();
            assertTrue(pane.chartForTests().mixtureReadoutForTests().startsWith("λ"), pane.chartForTests().mixtureReadoutForTests());
        });
    }

    @Test
    void filterListShowsMixtureInTheTunesUnit() throws Throwable {
        SwingUtilities.invokeAndWait(() -> {
            com.rusefi.ui.widgets.tune.autotune.SettingsTabsAccess tabs = new com.rusefi.ui.widgets.tune.autotune.SettingsTabsAccess(
                s -> { }, r -> { });
            com.rusefi.ui.widgets.tune.autotune.AutotuneSettings st = new com.rusefi.ui.widgets.tune.autotune.AutotuneSettings();
            tabs.load(st, new com.rusefi.ui.widgets.tune.autotune.Roles(), java.util.Collections.emptySet());
            JTable t = tabs.filterTableForTests();
            assertEquals("Mixture", t.getValueAt(1, 1));
            assertEquals("lambda >= 0.6 && lambda <= 1.6", t.getValueAt(1, 2));
            tabs.setAfrDisplay(true);
            assertEquals("afr >= 8.8 && afr <= 23.5", t.getValueAt(1, 2));
            tabs.setAfrDisplay(false);
            assertEquals("lambda >= 0.6 && lambda <= 1.6", t.getValueAt(1, 2), "and back");
        });
    }

    @Test
    void mappingIsATabOfTuningSettingsAndAutoUpdateShowsOnTheAutofillButton() throws Throwable {
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.toggleSimulatorForTests();
            assertEquals("Autofill", pane.autofillButtonTextForTests());
            pane.setAutofillAutoUpdate(new com.rusefi.ui.widgets.tune.autotune.Autofill.Options(), true, 300);
            assertTrue(pane.autofillButtonTextForTests().matches("Autofill ⟳ \\d+:\\d\\d"), pane.autofillButtonTextForTests());
            assertTrue(pane.autofillButtonTextForTests().startsWith("Autofill ⟳ 5:") || pane.autofillButtonTextForTests().equals("Autofill ⟳ 4:59"));
            assertEquals(300, pane.autoUpdateSeconds());
            pane.setAutofillAutoUpdate(null, false, 300);
            assertEquals("Autofill", pane.autofillButtonTextForTests());

            JTabbedPane tabs = pane.settingsWindowTabsForTests();
            assertEquals(2, tabs.getTabCount());
            assertEquals("Tuning", tabs.getTitleAt(0));
            assertEquals("Mapping", tabs.getTitleAt(1));
            pane.toggleSimulatorForTests();
        });
    }

    @Test
    void graphAndCoverageHideAndAllRisksOpen() throws Throwable {
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.toggleSimulatorForTests();
            try {
                // start from shown, whatever an earlier run left in the preferences
                if (!pane.chartToggleForTests().isSelected()) {
                    pane.chartToggleForTests().doClick();
                }
                if (!pane.coverageToggleForTests().isSelected()) {
                    pane.coverageToggleForTests().doClick();
                }
                assertTrue(pane.chartShownForTests());
                assertEquals("▾ Mixture graph", pane.chartToggleForTests().getText());
                pane.chartToggleForTests().doClick();
                assertFalse(pane.chartShownForTests());
                assertEquals("▸ Mixture graph", pane.chartToggleForTests().getText());
                pane.coverageToggleForTests().doClick();
                assertFalse(pane.coverageShownForTests());
                pane.chartToggleForTests().doClick();
                pane.coverageToggleForTests().doClick();
                assertTrue(pane.chartShownForTests());
                assertTrue(pane.coverageShownForTests());

                // a fresh simulator table has more than two risks: "+N more" opens them all
                java.util.List<Component> items = pane.riskItemsForTests();
                AbstractButton more = (AbstractButton) items.get(items.size() - 1);
                assertTrue(more.getText().contains("more"), more.getText());
                int hidden = Integer.parseInt(more.getText().replaceAll("[^0-9]", ""));
                more.doClick();
                items = pane.riskItemsForTests();
                assertEquals(2 + hidden + 1, items.size(), "every risk and the Show less button");
                AbstractButton less = (AbstractButton) items.get(items.size() - 1);
                assertTrue(less.getText().contains("Show less"));
                less.doClick();
                assertEquals(3, pane.riskItemsForTests().size());
            } finally {
                pane.toggleSimulatorForTests();
            }
        });
    }

    @Test
    void resetProgressStartsTheCountsAgainAndKeepsValuesAndLocks() throws Throwable {
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            VeAutotunePane pane = new VeAutotunePane(context);
            java.util.List<String> texts = new java.util.ArrayList<>();
            collectTexts(pane, texts);
            assertTrue(texts.contains("Reset progress"), texts.toString());
            assertFalse(texts.contains("Simulator"), "the simulator is off the page");
            pane.toggleSimulatorForTests();
            try {
                button(pane, "Start tuning").doClick();
                for (int i = 0; i < 1200; i++) {
                    pane.tick();
                }
                com.rusefi.ui.widgets.tune.autotune.VeLearner l = pane.session.learner();
                l.setLocked(java.util.Collections.singletonList(new int[]{5, 5}), true);
                double hits = 0;
                for (int r = 0; r < l.rows; r++) {
                    for (int c = 0; c < l.cols; c++) {
                        hits += l.hitSum(r, c);
                    }
                }
                assertTrue(hits > 0, "the drive collected hits");
                double[][] values = l.values();
                pane.resetProgress(false);
                for (int r = 0; r < l.rows; r++) {
                    for (int c = 0; c < l.cols; c++) {
                        assertEquals(0, l.hitSum(r, c), 1e-9);
                        assertEquals(0, l.confidence(r, c), 1e-9);
                        assertEquals(values[r][c], l.value(r, c), 1e-9, "VE values stay");
                        assertNotEquals(com.rusefi.ui.widgets.tune.autotune.VeLearner.Status.AUTO_LOCKED, l.status(r, c));
                    }
                }
                assertEquals(com.rusefi.ui.widgets.tune.autotune.VeLearner.Status.LOCKED, l.status(5, 5), "manual locks stay");
                assertEquals(0, pane.session.tunedTimeShare(), 1e-9);
            } finally {
                pane.toggleSimulatorForTests();
            }
        });
    }

    @Test
    void simulatorRunsOnTheTableEditor() throws Throwable {
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.toggleSimulatorForTests();
            TuningTableView view = pane.simViewForTests();
            assertNotNull(view, "the simulator's table is in Tuning's editor");
            JTable table = view.getTableForTests();
            assertEquals(16, table.getRowCount());
            assertEquals("60.0", table.getValueAt(0, 1).toString());

            java.util.List<String> toolbar = new java.util.ArrayList<>();
            collectTexts(view.getContent(), toolbar);
            assertTrue(toolbar.containsAll(java.util.Arrays.asList("Smooth", "Lock", "Unlock", "Lock tuned")), toolbar.toString());

            // learning shows in the editor
            button(pane, "Start tuning").doClick();
            for (int i = 0; i < 400; i++) {
                pane.tick();
            }
            pane.refreshSimulatorTableForTests();
            double[][] learned = pane.session.learner().values();
            int[] cell = view.toStoredCell(15, 1);
            assertEquals(learned[cell[0]][cell[1]], Double.parseDouble(table.getValueAt(15, 1).toString()), 0.051);

            // the editor's selection drives the lock tools; a hand edit reaches the learner
            table.changeSelection(0, 1, false, false);
            button(view.getContent(), "Lock").doClick();
            int[] top = view.toStoredCell(0, 1);
            assertTrue(pane.session.learner().isLocked(top[0], top[1]));
            table.setValueAt(77.0, 0, 1);
            assertEquals(77.0, pane.session.learner().value(top[0], top[1]), 1e-6);
            pane.toggleSimulatorForTests();
            assertNull(pane.simViewForTests(), "gone when the simulator stops");
        });
    }

    @Test
    void simulatorLearnsAndMovesTheCursorWithATuneLoaded() throws Throwable {
        java.io.InputStream is = VeAutotunePageTest.class.getResourceAsStream("/26october.ini");
        com.opensr5.ini.RawIniFile content = IniFileReaderUtil.read(is, "26october.ini");
        IniFileModel model = IniFileReaderUtil.readIniFile(content, "26october.ini", new com.opensr5.ini.IniFileMetaInfoImpl(content));
        java.io.File msq = new java.io.File(VeAutotunePageTest.class.getResource("/26october.msq").toURI());
        ConfigurationImage tune = com.rusefi.tune.xml.Msq.readTune(msq.getAbsolutePath()).asImage(model);
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(model);
            context.fireConfigImageChanged(tune);
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.tick();
            com.rusefi.ui.widgets.tune.autotune.AutotuneSession tuneSession = pane.session;
            assertNotNull(tuneSession);
            double[][] start = tuneSession.learner().values();
            // the INI's VeAnalyze filters are rows of the filter list; the RPM formula covers its RPM filters
            JTable filters = pane.filterTableForTests();
            java.util.List<String> names = new java.util.ArrayList<>();
            for (int r = 0; r < filters.getRowCount(); r++) {
                names.add(filters.getValueAt(r, 1) + ": " + filters.getValueAt(r, 2));
            }
            assertEquals(java.util.Arrays.asList("RPM: rpm >= 400 && rpm <= 9000", "Mixture: AFRValue >= 8.8 && AFRValue <= 23.5",
                "Minimum CLT: coolant < 60", "dTPS: deltaTps > 50", "VBatt: VBatt < 12", "Minimum TPS: TPSValue < 1"), names);

            pane.toggleSimulatorForTests();
            assertNotSame(tuneSession, pane.session, "the simulator runs its own session");
            button(pane, "Start tuning").doClick();
            int corrections = 0;
            for (int i = 0; i < 1500; i++) {
                pane.tick();
                if (Double.isFinite(pane.session.lastFactor())) {
                    corrections++;
                }
            }
            assertTrue(corrections > 1000, "VE error has a value while learning: " + corrections);
            assertTrue(pane.chartForTests().mixtureReadoutForTests().contains("target"), pane.chartForTests().mixtureReadoutForTests());
            double[][] learned = pane.session.learner().values();
            int changed = 0;
            for (int r = 0; r < learned.length; r++) {
                for (int c = 0; c < learned[0].length; c++) {
                    if (Math.abs(learned[r][c] - start[r][c]) > 0.05) {
                        changed++;
                    }
                }
            }
            assertTrue(changed > 0, "the simulator tunes cells");
            assertEquals(start[0][0], tuneSession.learner().values()[0][0], 1e-9, "the tune's own session is untouched");
            assertNotNull(pane.simViewForTests().liveCell(), "the blue cursor follows the simulated rpm and load");
        });
    }

    private static AbstractButton button(Container c, String text) {
        for (Component k : c.getComponents()) {
            if (k instanceof AbstractButton && text.equals(((AbstractButton) k).getText())) {
                return (AbstractButton) k;
            }
            if (k instanceof Container) {
                AbstractButton b = button((Container) k, text);
                if (b != null) {
                    return b;
                }
            }
        }
        return null;
    }

    @Test
    void cellsShowAChangeBarAndATuneCountPie() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(image());
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.tick();
            CalibrationDialogWidget widget = new CalibrationDialogWidget(context);
            widget.setAutotunePage(() -> pane);
            widget.update(VeAutotunePage.KEY, ini, image());
            JTable table = pane.veViewForTests().getTableForTests();
            // top-right cell (stored 1,1) raised to its limit, top-left (stored 1,0) left alone
            double start = pane.session.learner().value(1, 1);
            pane.session.learner().setValues(0, "test", java.util.Collections.singletonMap(new int[]{1, 1},
                start * (1 + pane.session.learner().totalLimitPercent(1, 1) / 100)));

            java.awt.image.BufferedImage raised = paintCell(table, 0, 2);
            assertTrue(hasColour(raised, 0x1d9e75, raised.getWidth() - 10, raised.getWidth()), "green bar up on the right");
            assertTrue(hasColour(raised, 0xc62828, raised.getWidth() - 10, raised.getWidth()), "red cap: at the limit");
            java.awt.image.BufferedImage untouched = paintCell(table, 0, 1);
            assertFalse(hasColour(untouched, 0x1d9e75, untouched.getWidth() - 10, untouched.getWidth()), "no change, no bar");
            assertFalse(hasColour(untouched, 0xd85a30, untouched.getWidth() - 10, untouched.getWidth()));

            // the Bar tick box hides the bars
            button(pane, "Change").doClick();
            java.awt.image.BufferedImage hidden = paintCell(table, 0, 2);
            assertFalse(hasColour(hidden, 0x1d9e75, hidden.getWidth() - 10, hidden.getWidth()), "bar hidden");
            button(pane, "Change").doClick();

            // pointing at a cell count frames that group's cells
            pane.session.learner().setLocked(java.util.Collections.singletonList(new int[]{0, 0}), true);
            pane.highlightGroup(com.rusefi.ui.widgets.tune.autotune.VeLearner.Status.LOCKED);
            assertTrue(hasColour(paintCell(table, 1, 1), 0x00b8d4, 0, 84), "locked cell framed");
            assertFalse(hasColour(paintCell(table, 0, 1), 0x00b8d4, 0, 84), "others not");
            pane.highlightGroup(null);
            assertFalse(hasColour(paintCell(table, 1, 1), 0x00b8d4, 0, 84), "frame gone with the pointer");
        });
    }

    private static java.awt.image.BufferedImage paintCell(JTable table, int row, int column) {
        JComponent cell = (JComponent) table.prepareRenderer(table.getCellRenderer(row, column), row, column);
        cell.setSize(84, 26);
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(84, 26, java.awt.image.BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        cell.paint(g);
        g.dispose();
        return img;
    }

    private static boolean hasColour(java.awt.image.BufferedImage img, int rgb, int fromX, int toX) {
        for (int x = Math.max(0, fromX); x < Math.min(img.getWidth(), toX); x++) {
            for (int y = 0; y < img.getHeight(); y++) {
                int p = img.getRGB(x, y) & 0xffffff;
                if (Math.abs((p >> 16) - (rgb >> 16)) < 12 && Math.abs(((p >> 8) & 0xff) - ((rgb >> 8) & 0xff)) < 12
                    && Math.abs((p & 0xff) - (rgb & 0xff)) < 12) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    void storedCellsFollowTheShownOrientation() throws Throwable {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            Node orientation = new Node();
            TuningTableView plain = new TuningTableView("VE", false, orientation);
            plain.displayTable(ini, "veTbl", image());
            assertArrayEquals(new int[]{1, 0}, plain.toStoredCell(0, 1), "top row is the highest load");
            assertNull(plain.toStoredCell(0, 0), "axis cells are not table cells");

            orientation.getChild("veTbl").setBoolProperty("flip_xy", true);
            TuningTableView flipped = new TuningTableView("VE", false, orientation);
            flipped.displayTable(ini, "veTbl", image());
            assertArrayEquals(new int[]{0, 1}, flipped.toStoredCell(0, 1), "rows are rpm once flipped");
        });
    }
}
