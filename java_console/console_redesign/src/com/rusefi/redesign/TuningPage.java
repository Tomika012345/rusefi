package com.rusefi.redesign;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.widgets.tune.CalibrationDialogWidget;

import javax.swing.*;
import java.awt.*;
import java.util.function.Consumer;

/**
 * The Tuning page: the settings page picked in the navigation tree, in the stock settings editor. Edits go
 * into the stock Tuning tab's working tune through {@link UIContext#applyTuneEdit}, so writing to the ECU,
 * undo, autosave and burning stay the stock console's; only the bytes this page changed are copied, so
 * edits made elsewhere in the meantime are kept.
 */
final class TuningPage extends JPanel {
    private final UIContext context;
    private final JLabel title = Rd.label("", Rd.BRIGHT);
    private final JLabel note = Rd.label("", Rd.DIM);
    private final JPanel body = Rd.panel(new BorderLayout());
    private final Consumer<ConfigurationImage> imageListener = this::onTuneChanged;
    private CalibrationDialogWidget widget;
    private String key;
    private String name;
    /** The tune as this page last saw it: what an edit is compared with. */
    private byte[] seen;

    TuningPage(UIContext context) {
        super(new BorderLayout());
        this.context = context;
        setBackground(Rd.BG);
        JPanel head = Rd.panel(new BorderLayout());
        head.setBorder(BorderFactory.createCompoundBorder(Rd.line(0, 0, 1, 0), BorderFactory.createEmptyBorder(6, 12, 6, 12)));
        title.setFont(Rd.uiBold(15f));
        head.add(title, BorderLayout.WEST);
        note.setFont(Rd.ui(Rd.TEXT - 1));
        head.add(note, BorderLayout.EAST);
        add(head, BorderLayout.NORTH);
        add(body, BorderLayout.CENTER);
        showEmpty();
        context.addConfigImageListener(imageListener);
    }

    void dispose() {
        context.removeConfigImageListener(imageListener);
    }

    void editedForTests(ConfigurationImage changed) {
        edited(changed);
    }

    String keyForTests() {
        return key;
    }

    /** Opens a settings page by its INI key. */
    void open(String key, String name) {
        IniFileModel ini = context.iniFileState.getIniFileModel();
        ConfigurationImage image = context.getCurrentConfigurationImage();
        if (ini == null || image == null) {
            title.setText(name);
            note.setText("Waiting for the ECU's tune");
            return;
        }
        this.key = key;
        this.name = name;
        if (widget == null) {
            widget = new CalibrationDialogWidget(context);
            widget.setOnConfigChange(this::edited);
            body.removeAll();
            body.add(widget.getContentPane(), BorderLayout.CENTER);
        }
        seen = image.getContent().clone();
        widget.update(key, ini, image.clone());
        title.setText(name);
        note.setText("");
        body.revalidate();
        body.repaint();
    }

    private void edited(ConfigurationImage changed) {
        byte[] now = changed.getContent();
        byte[] before = seen;
        if (before == null || before.length != now.length) {
            return;
        }
        boolean applied = context.applyTuneEdit(tune -> {
            byte[] target = tune.getContent();
            for (int i = 0; i < now.length && i < target.length; i++) {
                if (now[i] != before[i]) {
                    target[i] = now[i];
                }
            }
        });
        if (applied) {
            seen = now.clone();
            note.setText("");
        } else {
            note.setText("Not applied: the console is not ready to edit the tune");
        }
    }

    /** A tune change from elsewhere (undo, a load, another window) reloads the page; its own edits do not. */
    private void onTuneChanged(ConfigurationImage image) {
        if (widget == null || key == null || image == null) {
            return;
        }
        if (seen != null && java.util.Arrays.equals(seen, image.getContent())) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            ConfigurationImage current = context.getCurrentConfigurationImage();
            if (current != null && (seen == null || !java.util.Arrays.equals(seen, current.getContent()))) {
                open(key, name);
            }
        });
    }

    private void showEmpty() {
        title.setText("Tuning");
        JPanel p = Rd.panel(new GridBagLayout());
        JLabel hint = Rd.label("Pick a setting in the tree on the left.", Rd.DIM);
        p.add(hint);
        body.removeAll();
        body.add(p, BorderLayout.CENTER);
    }
}
