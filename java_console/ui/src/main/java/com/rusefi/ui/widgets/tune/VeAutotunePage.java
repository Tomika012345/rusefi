package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.SubMenuModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.VeAnalyzeMap;
import com.opensr5.ini.field.IniField;

import javax.swing.tree.DefaultMutableTreeNode;
import java.util.Enumeration;
import java.util.List;

/**
 * [tag:ve_autotune_page] The VE autotuner as a page of the Tuning menu, which the INI does not declare.
 * It goes right after the page that shows the tuned VE table (the INI's first {@code veAnalyzeMap}),
 * and opens in the plot area like any other page ({@link CalibrationDialogWidget} hosts
 * {@link VeAutotunePane} there). INIs without a VE analysis map get no such page.
 */
public final class VeAutotunePage {
    /** Not an INI name, so it never collides with a dialog, table or curve. */
    public static final String KEY = "rusefi.veAutotune";
    public static final String NAME = "VE Autotune";

    private VeAutotunePage() {
    }

    public static boolean isKey(String key) {
        return KEY.equals(key);
    }

    /** The VE table the autotuner tunes first, or null when the INI has no VE analysis map. */
    static String firstTableId(IniFileModel ini) {
        if (ini == null) {
            return null;
        }
        List<VeAnalyzeMap> maps = ini.getVeAnalyzeMaps();
        return maps == null || maps.isEmpty() ? null : maps.get(0).getTableName();
    }

    /** Adds the page to a menu tree filled from {@code ini}; does nothing twice or without a VE analysis map. */
    static void addToMenu(DefaultMutableTreeNode root, IniFileModel ini) {
        String tableId = firstTableId(ini);
        if (tableId == null || find(root) != null || root.getChildCount() == 0) {
            return;
        }
        DefaultMutableTreeNode page = new DefaultMutableTreeNode(new SubMenuModel(KEY, NAME));
        DefaultMutableTreeNode vePage = pageShowing(root, ini, tableId);
        if (vePage != null && vePage.getParent() != null) {
            DefaultMutableTreeNode parent = (DefaultMutableTreeNode) vePage.getParent();
            parent.insert(page, parent.getIndex(vePage) + 1);
        } else {
            ((DefaultMutableTreeNode) root.getChildAt(0)).add(page);
        }
    }

    static DefaultMutableTreeNode find(DefaultMutableTreeNode root) {
        Enumeration<?> nodes = root.preorderEnumeration();
        while (nodes.hasMoreElements()) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) nodes.nextElement();
            Object user = node.getUserObject();
            if (user instanceof SubMenuModel && isKey(((SubMenuModel) user).getKey())) {
                return node;
            }
        }
        return null;
    }

    /** The first menu page whose settings include the table's values. */
    private static DefaultMutableTreeNode pageShowing(DefaultMutableTreeNode root, IniFileModel ini, String tableId) {
        TableModel table = TablePages.find(ini, tableId);
        String values = table == null ? null : table.getZBinsConstant();
        if (values == null) {
            return null;
        }
        Enumeration<?> nodes = root.preorderEnumeration();
        while (nodes.hasMoreElements()) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) nodes.nextElement();
            Object user = node.getUserObject();
            if (!(user instanceof SubMenuModel)) {
                continue;
            }
            for (IniField field : SettingsMenuTree.pageFields(ini, ((SubMenuModel) user).getKey())) {
                if (values.equals(field.getName())) {
                    return node;
                }
            }
        }
        return null;
    }
}
