package com.rusefi.redesign;

import com.opensr5.ini.GaugeModel;
import com.opensr5.ini.IniFileModel;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The navigation tree on the window's left: the window's pages, then every INI gauge by category. A page
 * opens on click; a gauge goes onto the dashboard. The search box filters gauges by title or channel.
 */
final class NavTree extends JPanel {
    /** A gauge leaf: shows the INI title, carries the gauge name. */
    static final class GaugeNode {
        final String name;
        final String title;

        GaugeNode(String name, String title) {
            this.name = name;
            this.title = title;
        }

        @Override
        public String toString() {
            return title;
        }
    }

    /** A page leaf. */
    static final class PageNode {
        final String page;

        PageNode(String page) {
            this.page = page;
        }

        @Override
        public String toString() {
            return page;
        }
    }

    private final String[] pages;
    private final Consumer<String> onPage;
    private final Consumer<String> onGauge;
    private final JTree tree = new JTree(new DefaultMutableTreeNode());
    private final JTextField search = new JTextField();
    private IniFileModel ini;

    NavTree(String[] pages, Consumer<String> onPage, Consumer<String> onGauge) {
        super(new BorderLayout());
        this.pages = pages;
        this.onPage = onPage;
        this.onGauge = onGauge;
        setBackground(Rd.BG);
        setBorder(Rd.line(0, 0, 0, 1));
        setPreferredSize(new Dimension(250, 400));

        search.setFont(Rd.ui(Rd.TEXT - 0.5f));
        search.setBackground(Rd.PANEL);
        search.setForeground(Rd.FG);
        search.setCaretColor(Rd.FG);
        search.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Rd.LINE),
            BorderFactory.createEmptyBorder(4, 6, 4, 6)));
        search.putClientProperty("JTextField.placeholderText", "Search gauges");
        search.setToolTipText("Filter gauges by title or channel");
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
        JPanel top = Rd.panel(new BorderLayout());
        top.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        top.add(search, BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);

        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setBackground(Rd.BG);
        tree.setRowHeight(22);
        tree.setToggleClickCount(1);
        tree.setCellRenderer(new Renderer());
        ToolTipManager.sharedInstance().registerComponent(tree);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                TreePath path = tree.getPathForLocation(e.getX(), e.getY());
                if (path == null) {
                    return;
                }
                Object user = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
                if (user instanceof PageNode) {
                    onPage.accept(((PageNode) user).page);
                } else if (user instanceof GaugeNode) {
                    onGauge.accept(((GaugeNode) user).name);
                }
            }
        });
        add(Rd.scroll(tree), BorderLayout.CENTER);
        rebuild();
    }

    void setModel(IniFileModel ini) {
        this.ini = ini;
        rebuild();
    }

    void selectPage(String page) {
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) tree.getModel().getRoot();
        for (int i = 0; i < root.getChildCount(); i++) {
            DefaultMutableTreeNode group = (DefaultMutableTreeNode) root.getChildAt(i);
            for (int k = 0; k < group.getChildCount(); k++) {
                DefaultMutableTreeNode n = (DefaultMutableTreeNode) group.getChildAt(k);
                if (n.getUserObject() instanceof PageNode && ((PageNode) n.getUserObject()).page.equals(page)) {
                    tree.setSelectionPath(new TreePath(n.getPath()));
                    return;
                }
            }
        }
    }

    int gaugeCountForTests() {
        int count = 0;
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) tree.getModel().getRoot();
        java.util.Enumeration<?> e = root.depthFirstEnumeration();
        while (e.hasMoreElements()) {
            if (((DefaultMutableTreeNode) e.nextElement()).getUserObject() instanceof GaugeNode) {
                count++;
            }
        }
        return count;
    }

    void setSearchForTests(String text) {
        search.setText(text);
    }

    private void rebuild() {
        String filter = search.getText().trim().toLowerCase(Locale.ROOT);
        DefaultMutableTreeNode root = new DefaultMutableTreeNode();
        DefaultMutableTreeNode pageGroup = new DefaultMutableTreeNode("Pages");
        for (String p : pages) {
            pageGroup.add(new DefaultMutableTreeNode(new PageNode(p)));
        }
        if (filter.isEmpty()) {
            root.add(pageGroup);
        }
        DefaultMutableTreeNode gauges = new DefaultMutableTreeNode("Gauges");
        for (Map.Entry<String, List<GaugeModel>> e : GaugeGrid.byCategory(ini).entrySet()) {
            DefaultMutableTreeNode category = new DefaultMutableTreeNode(e.getKey());
            for (GaugeModel m : e.getValue()) {
                String title = m.getTitleValue().isExpression() ? m.getName() : m.getTitle();
                if (!filter.isEmpty() && !title.toLowerCase(Locale.ROOT).contains(filter)
                    && !m.getChannel().toLowerCase(Locale.ROOT).contains(filter)) {
                    continue;
                }
                category.add(new DefaultMutableTreeNode(new GaugeNode(m.getName(), title)));
            }
            if (category.getChildCount() > 0) {
                gauges.add(category);
            }
        }
        root.add(gauges);
        tree.setModel(new DefaultTreeModel(root));
        tree.expandPath(new TreePath(new Object[]{root, gauges}));
        if (filter.isEmpty()) {
            tree.expandPath(new TreePath(new Object[]{root, pageGroup}));
        } else {
            for (int i = 0; i < tree.getRowCount(); i++) {
                tree.expandRow(i);
            }
        }
    }

    private static final class Renderer extends DefaultTreeCellRenderer {
        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected, boolean expanded,
                                                      boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, false);
            Object user = ((DefaultMutableTreeNode) value).getUserObject();
            boolean group = !(user instanceof PageNode) && !(user instanceof GaugeNode);
            boolean top = ((DefaultMutableTreeNode) value).getLevel() == 1;
            setIcon(null);
            setOpaque(true);
            setFont(top ? Rd.uiBold(11f) : Rd.ui(Rd.TEXT - 0.5f));
            setText(top ? String.valueOf(user).toUpperCase(Locale.ROOT) : String.valueOf(user));
            setForeground(selected ? Rd.BRIGHT : top ? Rd.DIM : group ? Rd.FG : Rd.FG);
            setBackground(selected ? Rd.INFO_BG : Rd.BG);
            setBorder(BorderFactory.createEmptyBorder(1, 4, 1, 6));
            if (user instanceof GaugeNode) {
                setToolTipText(((GaugeNode) user).name + ": click to put it on the dashboard");
            } else {
                setToolTipText(null);
            }
            return this;
        }
    }
}
