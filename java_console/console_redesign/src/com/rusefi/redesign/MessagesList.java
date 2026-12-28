package com.rusefi.redesign;

import com.rusefi.core.MessagesCentral;

import javax.swing.*;
import java.awt.*;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;

/** The newest ECU messages from the stock message feed: time in grey, message text, warnings in amber. */
final class MessagesList extends JComponent {
    private static final int KEEP = 200;
    private static final int ROW = 19;

    private final Deque<String[]> lines = new ArrayDeque<>();
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);
    private final MessagesCentral.MessageListener listener = (clazz, message) -> add(message);

    MessagesList() {
        setOpaque(true);
        setBackground(Rd.PANEL);
    }

    void attach() {
        MessagesCentral.getInstance().addListener(listener);
    }

    void detach() {
        MessagesCentral.getInstance().removeListener(listener);
    }

    void add(String message) {
        if (message == null || message.trim().isEmpty()) {
            return;
        }
        lines.addFirst(new String[]{time.format(new Date()), message.trim()});
        while (lines.size() > KEEP) {
            lines.removeLast();
        }
        revalidate();
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(300, Math.max(ROW, lines.size() * ROW + 8));
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        Rd.antialias(g);
        g.setColor(Rd.PANEL);
        g.fillRect(0, 0, getWidth(), getHeight());
        g.setFont(Rd.ui(12f));
        FontMetrics fm = g.getFontMetrics();
        int y = 6 + fm.getAscent();
        if (lines.isEmpty()) {
            g.setColor(Rd.FAINT);
            g.drawString("No messages yet", 8, y);
        }
        for (String[] line : lines) {
            g.setColor(Rd.MUTED);
            g.drawString(line[0], 8, y);
            int x = 8 + fm.stringWidth(line[0]) + 6;
            String lower = line[1].toLowerCase(Locale.ROOT);
            boolean warn = lower.contains("warn") || lower.contains("error") || lower.contains("fail");
            g.setColor(warn ? Rd.AMBER : Rd.TEXT);
            g.drawString(RoundGauge.fit(line[1], fm, getWidth() - x - 6), x, y);
            y += ROW;
        }
        g.dispose();
    }
}
