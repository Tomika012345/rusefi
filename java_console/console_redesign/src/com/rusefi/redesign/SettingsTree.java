package com.rusefi.redesign;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.*;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Locale;
import java.util.function.BiConsumer;

/**
 * The tuning navigation on the window's left: the INI's menus (base engine, fuel, ignition and so on) with
 * their groups and pages. A page the INI hides for this tune is left out; one it disables is shown dim
 * and does not open. The search box filters pages by name, keeping their menus.
 */
final class SettingsTree extends JPanel {
    /** A page: an INI dialog, table or curve key with its menu name. */
    static final class Page {
        final String key;
        final String name;
        final boolean enabled;

        Page(String key, String name, boolean enabled) {
            this.key = key;
            this.name = name;
            this.enabled = enabled;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private final BiConsumer<String, String> onOpen;
    private final JTree tree = new JTree(new DefaultMutableTreeNode());
    private final JTextField search = new JTextField();
    private IniFileModel ini;
    private ConfigurationImage image;
    private String openKey;

    SettingsTree(BiConsumer<String, String> onOpen) {
        super(new BorderLayout());
        this.onOpen = onOpen;
        setBackground(Rd.BG);
        setBorder(Rd.line(0, 0, 0, 1));
        setPreferredSize(new Dimension(250, 400));

        search.setFont(Rd.ui(Rd.TEXT - 0.5f));
        search.setBackground(Rd.PANEL);
        search.setForeground(Rd.FG);
        search.setCaretColor(Rd.FG);
        search.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Rd.LINE),
            BorderFactory.createEmptyBorder(4, 6, 4, 6)));
        search.putClientProperty("JTextField.placeholderText", "Search settings");
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                rebuild();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                rebuild();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                rebuild();
            }
        });
        JPanel top = Rd.panel(new BorderLayout(0, 6));
        top.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        JLabel title = Rd.label("SETTINGS", Rd.DIM);
        title.setFont(Rd.uiBold(11f));
        title.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 0));
        top.add(title, BorderLayout.NORTH);
        top.add(search, BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);

        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setBackground(Rd.BG);
        tree.setRowHeight(22);
        tree.setToggleClickCount(1);
        tree.setCellRenderer(new Renderer());
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                TreePath path = tree.getPathForLocation(e.getX(), e.getY());
                if (path == null) {
                    return;
                }
                Object user = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
                if (user instanceof Page && ((Page) user).enabled) {
                    openKey = ((Page) user).key;
                    onOpen.accept(((Page) user).key, ((Page) user).name);
                }
            }
        });
        add(Rd.scroll(tree), BorderLayout.CENTER);
    }

    void setModel(IniFileModel ini, ConfigurationImage image) {
        this.ini = ini;
        this.image = image;
        rebuild();
    }

    /** A new tune can enable or hide pages; the tree follows without losing what is open. */
    void setImage(ConfigurationImage image) {
        this.image = image;
        rebuild();
    }

    int pageCountForTests() {
        int count = 0;
        java.util.Enumeration<?> e = ((DefaultMutableTreeNode) tree.getModel().getRoot()).depthFirstEnumeration();
        while (e.hasMoreElements()) {
            if (((DefaultMutableTreeNode) e.nextElement()).getUserObject() instanceof Page) {
                count++;
            }
        }
        return count;
    }

    void setSearchForTests(String text) {
        search.setText(text);
    }

    void expandForTests(int menus) {
        for (int i = 0; i < Math.min(menus, tree.getRowCount()); i++) {
            tree.expandRow(i);
        }
    }

    private void rebuild() {
        java.util.Set<String> expanded = new java.util.HashSet<>();
        for (int i = 0; i < tree.getRowCount(); i++) {
            if (tree.isExpanded(i)) {
                expanded.add(String.valueOf(tree.getPathForRow(i).getLastPathComponent()));
            }
        }
        String filter = search.getText().trim().toLowerCase(Locale.ROOT);
        DefaultMutableTreeNode root = new DefaultMutableTreeNode();
        if (ini != null && ini.getMenus() != null) {
            for (MenuModel menu : ini.getMenus()) {
                DefaultMutableTreeNode node = new DefaultMutableTreeNode(clean(menu.getName()));
                addItems(node, menu.getItems(), filter, clean(menu.getName()).toLowerCase(Locale.ROOT).contains(filter));
                if (node.getChildCount() > 0) {
                    root.add(node);
                }
            }
        }
        tree.setModel(new DefaultTreeModel(root));
        for (int i = 0; i < tree.getRowCount(); i++) {
            Object last = tree.getPathForRow(i).getLastPathComponent();
            if (!filter.isEmpty() || expanded.contains(String.valueOf(last))) {
                tree.expandRow(i);
            }
            Object user = ((DefaultMutableTreeNode) last).getUserObject();
            if (user instanceof Page && ((Page) user).key.equals(openKey)) {
                tree.setSelectionRow(i);
            }
        }
    }

    private void addItems(DefaultMutableTreeNode parent, java.util.List<com.opensr5.ini.MenuItem> items, String filter, boolean parentMatches) {
        for (com.opensr5.ini.MenuItem item : items) {
            if (item instanceof GroupMenuModel) {
                GroupMenuModel group = (GroupMenuModel) item;
                DefaultMutableTreeNode node = new DefaultMutableTreeNode(clean(group.getName()));
                boolean matches = parentMatches || clean(group.getName()).toLowerCase(Locale.ROOT).contains(filter);
                addItems(node, group.getItems(), filter, matches);
                if (node.getChildCount() > 0) {
                    parent.add(node);
                }
            } else if (item instanceof SubMenuModel) {
                SubMenuModel sub = (SubMenuModel) item;
                if (sub.getKey() == null || SeparatorMenuItem.STD_SEPARATOR.equals(sub.getKey())) {
                    continue;
                }
                if (Boolean.FALSE.equals(condition(sub.getVisibleExpression()))) {
                    continue;
                }
                String name = clean(sub.getName());
                if (!filter.isEmpty() && !parentMatches && !name.toLowerCase(Locale.ROOT).contains(filter)) {
                    continue;
                }
                boolean enabled = !Boolean.FALSE.equals(condition(sub.getEnableExpression()));
                parent.add(new DefaultMutableTreeNode(new Page(sub.getKey(), name, enabled)));
            }
        }
    }

    private Boolean condition(String expression) {
        if (expression == null || expression.trim().isEmpty() || ini == null || image == null) {
            return null;
        }
        try {
            return ExpressionEvaluator.evaluateBooleanExpression(expression, ini, image);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** INI menu names carry mnemonics ("&Fuel"); the tree shows them plain. */
    static String clean(String name) {
        return name == null ? "" : name.replace("&", "").trim();
    }

    private static final class Renderer extends DefaultTreeCellRenderer {
        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded,
                                                      boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, false);
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) value;
            Object user = node.getUserObject();
            boolean top = node.getLevel() == 1;
            boolean page = user instanceof Page;
            boolean enabled = !page || ((Page) user).enabled;
            setIcon(null);
            setOpaque(true);
            setFont(top ? Rd.uiBold(Rd.TEXT - 0.5f) : Rd.ui(Rd.TEXT - 0.5f));
            setText(String.valueOf(user));
            setForeground(!enabled ? Rd.DISABLED : selected ? Rd.BRIGHT : top ? Rd.BRIGHT : page ? Rd.FG : Rd.DIM);
            setBackground(selected && page ? Rd.INFO_BG : Rd.BG);
            setBorder(BorderFactory.createEmptyBorder(1, 4, 1, 6));
            setToolTipText(page && !enabled ? "Not used with the current settings" : null);
            return this;
        }
    }
}
