package com.rusefi.redesign;

import com.opensr5.ini.GaugeModel;
import com.opensr5.ini.IniFileModel;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** A small window listing every INI gauge by category, with search; clicking one picks it and closes. */
final class GaugePicker extends JDialog {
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

    private final IniFileModel ini;
    private final JTree tree = new JTree(new DefaultMutableTreeNode());
    private final JTextField search = new JTextField();

    GaugePicker(Window owner, IniFileModel ini, Consumer<String> onPick) {
        super(owner, "Choose a gauge", ModalityType.APPLICATION_MODAL);
        this.ini = ini;
        JPanel root = Rd.panel(new BorderLayout(0, 6));
        root.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        search.setFont(Rd.ui(Rd.TEXT - 0.5f));
        search.setBackground(Rd.PANEL);
        search.setForeground(Rd.FG);
        search.setCaretColor(Rd.FG);
        search.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Rd.LINE),
            BorderFactory.createEmptyBorder(4, 6, 4, 6)));
        search.putClientProperty("JTextField.placeholderText", "Search gauges by title or channel");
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
        root.add(search, BorderLayout.NORTH);
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setBackground(Rd.BG);
        tree.setRowHeight(22);
        tree.setToggleClickCount(1);
        tree.setCellRenderer(new DefaultTreeCellRenderer() {
            @Override
            public Component getTreeCellRendererComponent(JTree t, Object value, boolean selected, boolean expanded,
                                                          boolean leaf, int row, boolean hasFocus) {
                super.getTreeCellRendererComponent(t, value, selected, expanded, leaf, row, false);
                Object user = ((DefaultMutableTreeNode) value).getUserObject();
                setIcon(null);
                setOpaque(true);
                boolean gauge = user instanceof GaugeNode;
                setFont(gauge ? Rd.ui(Rd.TEXT - 0.5f) : Rd.uiBold(Rd.TEXT - 0.5f));
                setForeground(selected ? Rd.BRIGHT : gauge ? Rd.FG : Rd.BRIGHT);
                setBackground(selected && gauge ? Rd.INFO_BG : Rd.BG);
                setBorder(BorderFactory.createEmptyBorder(1, 4, 1, 6));
                setToolTipText(gauge ? ((GaugeNode) user).name : null);
                return this;
            }
        });
        ToolTipManager.sharedInstance().registerComponent(tree);
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                TreePath path = tree.getPathForLocation(e.getX(), e.getY());
                if (path == null) {
                    return;
                }
                Object user = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
                if (user instanceof GaugeNode) {
                    onPick.accept(((GaugeNode) user).name);
                    dispose();
                }
            }
        });
        root.add(Rd.scroll(tree), BorderLayout.CENTER);
        setContentPane(root);
        root.registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW);
        rebuild();
        setSize(380, 560);
        setLocationRelativeTo(owner);
    }

    int gaugeCountForTests() {
        int count = 0;
        java.util.Enumeration<?> e = ((DefaultMutableTreeNode) tree.getModel().getRoot()).depthFirstEnumeration();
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
                root.add(category);
            }
        }
        tree.setModel(new DefaultTreeModel(root));
        if (!filter.isEmpty()) {
            for (int i = 0; i < tree.getRowCount(); i++) {
                tree.expandRow(i);
            }
        }
    }
}
