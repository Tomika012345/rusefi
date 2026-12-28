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
    private static final int ROW = 17;

    private final Deque<String[]> lines = new ArrayDeque<>();
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);
    private final MessagesCentral.MessageListener listener = (clazz, message) -> add(message);

    MessagesList() {
        setOpaque(true);
        setBackground(Rd.BG);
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
        Rd.text(g);
        g.setColor(Rd.BG);
        g.fillRect(0, 0, getWidth(), getHeight());
        g.setFont(Rd.ui(Rd.TEXT - 0.5f));
        FontMetrics fm = g.getFontMetrics();
        int y = 6 + fm.getAscent();
        if (lines.isEmpty()) {
            g.setColor(Rd.DIM);
            g.drawString("No messages yet", 8, y);
        }
        for (String[] line : lines) {
            g.setFont(Rd.mono(Rd.TEXT - 1.5f));
            g.setColor(Rd.DIM);
            g.drawString(line[0], 10, y);
            int x = 10 + g.getFontMetrics().stringWidth(line[0]) + 8;
            g.setFont(Rd.ui(Rd.TEXT - 0.5f));
            String lower = line[1].toLowerCase(Locale.ROOT);
            boolean warn = lower.contains("warn") || lower.contains("error") || lower.contains("fail");
            String text = Rd.fit(line[1], fm, getWidth() - x - 6);
            g.setColor(warn ? Rd.WARN : Rd.FG);
            g.drawString(text, x, y);
            y += ROW;
        }
        g.dispose();
    }
}
