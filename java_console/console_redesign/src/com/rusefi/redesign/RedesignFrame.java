package com.rusefi.redesign;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.ui.UIContext;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.net.URI;
import java.util.prefs.Preferences;

/**
 * [tag:console_redesign] The redesigned main window. It runs on the stock console's
 * connection, INI and tune (the {@link UIContext} the stock console hands its add-on tabs); the stock window
 * stays open behind it as Window → Classic console for every page the new window does not have yet.
 */
final class RedesignFrame extends JFrame {
    static final String TITLE = "rusEFI";
    static final String[] PAGES = {"Tuning", "Dashboard", "Log viewer", "Knock", "Lua", "Sniffer", "Messages",
        "Device"};

    private final UIContext context;
    private final Window classic;
    private final LiveData data = new LiveData();
    private final DashboardPage dashboard;
    private final SettingsTree nav;
    private final TuningPage tuning;
    private final StockControls stock;
    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private final TabStrip tabs = new TabStrip(this::showPage);
    private final JLabel state = new JLabel();
    private final JLabel status = new JLabel();
    private final Timer sync;
    private IniFileModel shownIni;
    private ConfigurationImage shownImage;
    private String board = "no INI";
    private boolean demo;

    RedesignFrame(UIContext context, Window classic) {
        this(context, classic, Preferences.userRoot().node("rusefi/redesign"));
    }

    RedesignFrame(UIContext context, Window classic, Preferences prefs) {
        super(TITLE);
        this.context = context;
        this.classic = classic;
        dashboard = new DashboardPage(data, prefs);
        tuning = new TuningPage(context);
        stock = new StockControls(this);
        nav = new SettingsTree((key, name) -> {
            showPage("Tuning");
            tuning.open(key, name);
        });
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Rd.BG);
        root.add(header(), BorderLayout.NORTH);

        content.setBackground(Rd.BG);
        for (int i = 0; i < PAGES.length; i++) {
            String page = PAGES[i];
            content.add("Dashboard".equals(page) ? dashboard : "Tuning".equals(page) ? tuning : placeholder(page), page);
            tabs.addTab(page);
            KeyStroke key = KeyStroke.getKeyStroke(KeyEvent.VK_F1 + i, 0);
            root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(key, "page" + i);
            root.getActionMap().put("page" + i, new AbstractAction() {
                @Override
                public void actionPerformed(java.awt.event.ActionEvent e) {
                    showPage(page);
                }
            });
        }
        JPanel body = Rd.panel(new BorderLayout());
        body.add(nav, BorderLayout.WEST);
        body.add(content, BorderLayout.CENTER);
        root.add(body, BorderLayout.CENTER);
        root.add(statusBar(), BorderLayout.SOUTH);
        setContentPane(root);
        showPage("Dashboard");

        data.addListener(this::onData);
        dashboard.messages().attach();
        sync = new Timer(250, e -> syncModel());
        sync.start();
        data.start();
        stock.start();
        syncModel();
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                sync.stop();
                data.stop();
                stock.stop();
                tuning.dispose();
                dashboard.messages().detach();
            }
        });
        setSize(1600, 950);
        setMinimumSize(new Dimension(1100, 700));
    }

    /** Shows a demo engine instead of the connection, for screenshots and trying the window without an ECU. */
    void setDemo(LiveData.Source source) {
        demo = source != null;
        data.setDemoSource(source);
        onData();
    }

    LiveData dataForTests() {
        return data;
    }

    SettingsTree navForTests() {
        return nav;
    }

    TuningPage tuningForTests() {
        return tuning;
    }

    DashboardPage dashboardForTests() {
        return dashboard;
    }

    void syncForTests() {
        syncModel();
    }

    private void showPage(String page) {
        cards.show(content, page);
        tabs.select(page);
    }

    private void syncModel() {
        IniFileModel ini = context.iniFileState.getIniFileModel();
        ConfigurationImage image = context.getCurrentConfigurationImage();
        if (ini != shownIni) {
            shownIni = ini;
            shownImage = image;
            dashboard.setModel(ini, image);
            nav.setModel(ini, image);
            board = ini == null ? "no INI" : ini.getSignature();
        } else if (image != shownImage) {
            shownImage = image;
            dashboard.setImage(image);
            nav.setImage(image);
        }
    }

    private void onData() {
        dashboard.refresh();
        boolean connected = ConnectionStatusLogic.INSTANCE.isConnected();
        String target = null;
        try {
            target = context.getLinkManager().getConnectedEcuTarget().effectiveTarget();
        } catch (RuntimeException ignored) {
            // no link yet
        }
        String state = demo ? "DEMO" : connected ? "ONLINE" : "OFFLINE";
        String port = demo ? "demo engine" : target == null || target.isEmpty() ? "not connected" : target;
        this.state.setText("● " + state);
        this.state.setForeground(demo ? Rd.WARN : connected ? Rd.ON : Rd.ALERT);
        status.setText(port + "   ·   " + board + "   ·   " + Math.round(data.responseHz()) + " Hz   ·   Log: off");
    }

    // ------------------------------------------------------------------ header

    private JComponent header() {
        JPanel header = Rd.panel(new BorderLayout());
        JPanel menus = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        menus.setBackground(Rd.BG);
        menus.setBorder(Rd.line(0, 0, 1, 0));
        JLabel brand = new JLabel("rusEFI");
        brand.setFont(Rd.uiBold(Rd.TEXT));
        brand.setForeground(Rd.ACCENT);
        brand.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 8));
        menus.add(brand);
        menus.add(menu("File", item("Close this window", this::dispose)));
        JMenuItem[] view = new JMenuItem[PAGES.length];
        for (int i = 0; i < PAGES.length; i++) {
            String page = PAGES[i];
            view[i] = item(page + "   F" + (i + 1), () -> showPage(page));
        }
        menus.add(menu("View", view));
        menus.add(menu("Window", item("Classic console", this::showClassic), item("Full screen", this::toggleFullScreen)));
        menus.add(menu("Help", item("rusEFI wiki", () -> browse("https://wiki.rusefi.com/"))));
        header.add(menus, BorderLayout.NORTH);

        JPanel tabRow = Rd.panel(new BorderLayout());
        tabRow.setBorder(BorderFactory.createCompoundBorder(Rd.line(0, 0, 1, 0), BorderFactory.createEmptyBorder(2, 4, 0, 6)));
        tabRow.add(tabs, BorderLayout.WEST);
        JPanel tools = Rd.panel(new FlowLayout(FlowLayout.RIGHT, 2, 4));
        tools.add(stock.button("Undo", StockControls.UNDO, "Take back the last tune change"));
        tools.add(stock.button("Redo", StockControls.REDO, "Put back the last undone tune change"));
        tools.add(stock.button("Write", StockControls.WRITE, "Send the changed values to ECU RAM"));
        tools.add(stock.button("Burn", StockControls.BURN, "Save the tune to persistent ECU memory"));
        FlatButton full = new FlatButton("Full screen", "Full screen");
        full.addActionListener(e -> toggleFullScreen());
        tools.add(full);
        tabRow.add(tools, BorderLayout.EAST);
        header.add(tabRow, BorderLayout.CENTER);
        return header;
    }

    /** A menu title on the menu bar. */
    private static JComponent menu(String title, JMenuItem... items) {
        JLabel label = new JLabel(title);
        label.setFont(Rd.ui(Rd.TEXT - 0.5f));
        label.setForeground(Rd.FG);
        label.setBackground(Rd.BG);
        label.setOpaque(true);
        label.setBorder(BorderFactory.createEmptyBorder(4, 9, 4, 9));
        JPopupMenu popup = new JPopupMenu();
        popup.setBackground(Rd.BG);
        popup.setBorder(BorderFactory.createLineBorder(Rd.LINE));
        for (JMenuItem item : items) {
            popup.add(item);
        }
        label.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                popup.show(label, 0, label.getHeight());
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                label.setBackground(Rd.HOVER);
                label.setForeground(Rd.BRIGHT);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                label.setBackground(Rd.BG);
                label.setForeground(Rd.FG);
            }
        });
        return label;
    }

    private static JMenuItem item(String title, Runnable action) {
        JMenuItem item = new JMenuItem(title);
        item.setFont(Rd.ui(Rd.TEXT));
        item.setBackground(Rd.BG);
        item.setForeground(Rd.FG);
        item.addActionListener(e -> action.run());
        return item;
    }

    private void showClassic() {
        if (classic != null) {
            classic.setVisible(true);
            if (classic instanceof Frame) {
                ((Frame) classic).setExtendedState(((Frame) classic).getExtendedState() & ~Frame.ICONIFIED);
            }
            classic.toFront();
        }
    }

    private void toggleFullScreen() {
        setExtendedState(getExtendedState() == MAXIMIZED_BOTH ? NORMAL : MAXIMIZED_BOTH);
    }

    private static void browse(String url) {
        try {
            Desktop.getDesktop().browse(new URI(url));
        } catch (Exception ignored) {
            // no browser on this machine
        }
    }

    // ------------------------------------------------------------------ pages and status bar

    private JComponent placeholder(String page) {
        JPanel p = Rd.panel(new GridBagLayout());
        JPanel inner = Rd.panel(new GridLayout(0, 1, 0, 6));
        inner.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Rd.LINE),
            BorderFactory.createEmptyBorder(14, 24, 14, 24)));
        JLabel title = Rd.label(page, Rd.BRIGHT);
        title.setFont(Rd.uiBold(16f));
        title.setHorizontalAlignment(SwingConstants.CENTER);
        JLabel note = Rd.label("Not in the new window yet. It works in the classic console.", Rd.FG);
        note.setHorizontalAlignment(SwingConstants.CENTER);
        FlatButton open = new FlatButton("Open classic console", "Bring the classic console to the front");
        open.addActionListener(e -> showClassic());
        JPanel buttonRow = Rd.panel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        buttonRow.add(open);
        inner.add(title);
        inner.add(note);
        inner.add(buttonRow);
        p.add(inner);
        return p;
    }

    private JComponent statusBar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        bar.setBackground(Rd.BG);
        bar.setBorder(Rd.line(1, 0, 0, 0));
        state.setFont(Rd.uiBold(Rd.TEXT - 1.5f));
        state.setBorder(BorderFactory.createEmptyBorder(3, 10, 3, 10));
        bar.add(state);
        status.setFont(Rd.ui(Rd.TEXT - 1.5f));
        status.setForeground(Rd.DIM);
        status.setBorder(BorderFactory.createEmptyBorder(3, 2, 3, 4));
        bar.add(status);
        return bar;
    }
}
