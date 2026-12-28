package com.rusefi.redesign;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.ui.UIContext;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * [tag:console_redesign] The redesigned main window. It runs on the stock console's connection, INI and tune
 * (the {@link UIContext} the stock console hands its add-on tabs); the stock window stays open behind it as
 * Window → Classic console for every page the new window does not have yet.
 */
final class RedesignFrame extends JFrame {
    static final String TITLE = "rusEFI";
    static final String[] PAGES = {"Tuning", "Dashboard", "Log viewer", "Knock analyzer", "Lua scripting",
        "Engine sniffer", "Messages", "Device"};
    /** Pages built in the new window; the others point to the classic console. */
    private static final String[] BUILT = {"Dashboard"};

    private final UIContext context;
    private final Window classic;
    private final LiveData data = new LiveData();
    private final DashboardPage dashboard = new DashboardPage(data);
    private final CardLayout cards = new CardLayout();
    private final JPanel content = new JPanel(cards);
    private final TabStrip tabs = new TabStrip(this::showPage);
    private final Map<String, JComponent> pages = new LinkedHashMap<>();
    private final JLabel online = new JLabel();
    private final JLabel port = new JLabel();
    private final JLabel board = new JLabel();
    private final JLabel rate = new JLabel();
    private final JLabel log = new JLabel("Log: off");
    private final Timer sync;
    private IniFileModel shownIni;
    private ConfigurationImage shownImage;
    private boolean demo;

    RedesignFrame(UIContext context, Window classic) {
        super(TITLE);
        this.context = context;
        this.classic = classic;
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Rd.BG);
        root.add(header(), BorderLayout.NORTH);

        content.setBackground(Rd.LINE);
        content.setBorder(BorderFactory.createMatteBorder(1, 1, 1, 1, Rd.LINE));
        for (String page : PAGES) {
            JComponent c = "Dashboard".equals(page) ? dashboard : placeholder(page);
            pages.put(page, c);
            content.add(c, page);
            tabs.addTab(page);
        }
        root.add(content, BorderLayout.CENTER);
        root.add(statusBar(), BorderLayout.SOUTH);
        setContentPane(root);
        showPage("Dashboard");

        data.addListener(this::onData);
        dashboard.messages().attach();
        sync = new Timer(250, e -> syncModel());
        sync.start();
        data.start();
        syncModel();
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                sync.stop();
                data.stop();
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
            board.setText(ini == null ? "no INI" : ini.getSignature());
        } else if (image != shownImage) {
            shownImage = image;
            dashboard.setImage(image);
        }
    }

    private void onData() {
        dashboard.refresh();
        boolean connected = ConnectionStatusLogic.INSTANCE.isConnected();
        chip(online, demo ? "DEMO" : connected ? "ONLINE" : "OFFLINE",
            demo ? Rd.WARN_BG : connected ? Rd.ON_BG : Rd.ALERT_BG);
        String target = null;
        try {
            target = context.getLinkManager().getConnectedEcuTarget().effectiveTarget();
        } catch (RuntimeException ignored) {
            // no link yet
        }
        port.setText(demo ? "demo engine" : target == null || target.isEmpty() ? "not connected" : target);
        rate.setText(Math.round(data.responseHz()) + " Hz");
    }

    // ------------------------------------------------------------------ header

    private JComponent header() {
        JPanel header = Rd.panel(new BorderLayout());
        JPanel menus = Rd.panel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        menus.setBorder(BorderFactory.createCompoundBorder(Rd.line(0, 0, 1, 0), BorderFactory.createEmptyBorder(0, 4, 0, 0)));
        JLabel brand = Rd.label("rusEFI", Rd.uiBold(13f), Rd.BRAND);
        brand.setBorder(BorderFactory.createEmptyBorder(5, 6, 5, 10));
        menus.add(brand);
        menus.add(menu("File", item("Close this window", this::dispose)));
        JMenuItem[] view = new JMenuItem[PAGES.length];
        for (int i = 0; i < PAGES.length; i++) {
            String page = PAGES[i];
            view[i] = item(page, () -> showPage(page));
        }
        menus.add(menu("View", view));
        menus.add(menu("Window", item("Classic console", this::showClassic), item("Full screen", this::toggleFullScreen)));
        menus.add(menu("Help", item("rusEFI wiki", () -> browse("https://wiki.rusefi.com/"))));
        header.add(menus, BorderLayout.NORTH);

        JPanel tabRow = Rd.panel(new BorderLayout());
        tabRow.setBorder(BorderFactory.createEmptyBorder(4, 2, 0, 6));
        tabRow.add(tabs, BorderLayout.WEST);
        JPanel tools = Rd.panel(new FlowLayout(FlowLayout.RIGHT, 2, 3));
        IconButton undo = new IconButton(IconButton.Glyph.UNDO, "Undo");
        IconButton redo = new IconButton(IconButton.Glyph.REDO, "Redo");
        IconButton send = new IconButton(IconButton.Glyph.SEND, "Write to ECU");
        IconButton burn = new IconButton(IconButton.Glyph.BURN, "Burn to flash");
        IconButton logButton = new IconButton(IconButton.Glyph.LOG, "Start data log");
        for (IconButton b : new IconButton[]{undo, redo, send, burn, logButton}) {
            b.setEnabled(false);
            b.setToolTipText(b.getToolTipText() + " (on the Tuning page, coming next)");
        }
        IconButton full = new IconButton(IconButton.Glyph.FULLSCREEN, "Full screen");
        full.addActionListener(e -> toggleFullScreen());
        tools.add(undo);
        tools.add(redo);
        tools.add(separator());
        tools.add(send);
        tools.add(burn);
        tools.add(separator());
        tools.add(logButton);
        tools.add(separator());
        tools.add(full);
        tabRow.add(tools, BorderLayout.EAST);
        header.add(tabRow, BorderLayout.CENTER);
        return header;
    }

    private static JComponent separator() {
        JComponent s = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                g.setColor(Rd.LINE);
                g.fillRect(getWidth() / 2, (getHeight() - 14) / 2, 1, 14);
            }
        };
        s.setPreferredSize(new Dimension(9, 24));
        return s;
    }

    private static JComponent menu(String title, JMenuItem... items) {
        JLabel label = Rd.label(title, Rd.ui(12.5f), new Color(0xCFCFCF)); // [tag:fixed_color] design menu text
        label.setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 10));
        label.setOpaque(true);
        label.setBackground(Rd.BG);
        JPopupMenu popup = new JPopupMenu();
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
            }

            @Override
            public void mouseExited(MouseEvent e) {
                label.setBackground(Rd.BG);
            }
        });
        return label;
    }

    private static JMenuItem item(String title, Runnable action) {
        JMenuItem item = new JMenuItem(title);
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
        JPanel inner = Rd.panel(new GridLayout(0, 1, 0, 10));
        JLabel title = Rd.label(page, Rd.uiBold(16f), Rd.TEXT);
        title.setHorizontalAlignment(SwingConstants.CENTER);
        JLabel note = Rd.label("This page is not in the new window yet. It works in the classic console.", Rd.ui(12.5f), Rd.MUTED);
        note.setHorizontalAlignment(SwingConstants.CENTER);
        JButton open = new JButton("Open classic console");
        open.addActionListener(e -> showClassic());
        JPanel buttonRow = Rd.panel(new FlowLayout(FlowLayout.CENTER));
        buttonRow.add(open);
        inner.add(title);
        inner.add(note);
        inner.add(buttonRow);
        p.add(inner);
        return p;
    }

    private JComponent statusBar() {
        JPanel bar = Rd.panel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        bar.setBorder(Rd.line(1, 0, 0, 0));
        online.setFont(Rd.uiBold(11.5f));
        online.setForeground(Color.WHITE);
        online.setOpaque(true);
        online.setBorder(BorderFactory.createEmptyBorder(3, 12, 3, 12));
        bar.add(online);
        for (JLabel l : new JLabel[]{port, board, rate, log}) {
            l.setFont(Rd.ui(11.5f));
            l.setForeground(Rd.TEXT_2);
            l.setBorder(BorderFactory.createCompoundBorder(Rd.line(0, 0, 0, 1), BorderFactory.createEmptyBorder(3, 10, 3, 10)));
            bar.add(l);
        }
        return bar;
    }

    private static void chip(JLabel label, String text, Color bg) {
        label.setText(text);
        label.setBackground(bg);
    }
}
