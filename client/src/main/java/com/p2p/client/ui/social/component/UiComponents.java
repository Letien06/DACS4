package com.p2p.client.ui.social.component;

import com.p2p.client.ui.social.service.MediaTransfers;
import com.p2p.client.ui.social.service.RequestService;
import com.p2p.client.ui.social.service.ThumbnailCache;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.event.KeyEvent;
import java.util.Map;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import static com.p2p.client.ui.social.Values.bool;
import static com.p2p.client.ui.social.Values.name;
import static com.p2p.client.ui.social.Values.str;

/** Shared Swing controls, dialogs and the action source used while a request is pending. */
public final class UiComponents {
    private final JFrame owner;
    private final ThumbnailCache thumbnails;
    private final Supplier<MediaTransfers> media;

    public UiComponents(JFrame owner, ThumbnailCache thumbnails, Supplier<MediaTransfers> media) {
        this.owner = owner;
        this.thumbnails = thumbnails;
        this.media = media;
    }

    private JButton currentActionSource;

    public JButton button(String text, Runnable action) {
        JButton b = Theme.ghostButton(text);
        b.putClientProperty("html.disable", true);
        b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        b.setAlignmentX(Component.LEFT_ALIGNMENT);
        b.addActionListener(e -> runAction(b, action));
        return b;
    }

    public JButton primary(String text, Runnable action) {
        JButton b = Theme.primaryButton(text);
        b.addActionListener(e -> runAction(b, action));
        return b;
    }

    public void runAction(JButton source, Runnable action) {
        JButton previous = currentActionSource;
        currentActionSource = source;
        try {
            action.run();
        } finally {
            currentActionSource = previous;
        }
    }

    public JPanel horizontal(Component... components) {
        JPanel p = new JPanel(new WrapLayout());
        p.setOpaque(false);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        for (Component c : components) p.add(c);
        return p;
    }

    public JPanel vertical() {
        return new StackPanel();
    }

    public JPanel card() {
        JPanel p = new CardPanel();
        p.setBackground(Theme.SURFACE);
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER, 1),
                new EmptyBorder(16, 18, 16, 18)
        ));
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    public JLabel label(String text, boolean heading) {
        JLabel l = new JLabel(text);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        l.setBorder(new EmptyBorder(0, 0, 0, 4));
        l.putClientProperty("html.disable", true);
        l.setFont(Theme.font(heading ? Font.BOLD : Font.PLAIN, heading ? 20 : 13));
        l.setForeground(heading ? Theme.TEXT : Theme.TEXT);
        return l;
    }

    public JTextArea text(String value, int rows) {
        JTextArea a = new JTextArea(value, rows, 35);
        a.setLineWrap(true);
        a.setWrapStyleWord(true);
        a.setFont(Theme.font(Font.PLAIN, 13));
        a.setBackground(Theme.COMPOSER_BACKGROUND);
        a.setForeground(Theme.TEXT);
        a.setCaretColor(Theme.TEXT);
        a.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER, 1),
                new EmptyBorder(8, 10, 8, 10)
        ));
        return a;
    }

    public JTextArea readable(String value) {
        JTextArea a = text(value, Math.min(8, Math.max(1, value.length() / 70 + 1)));
        a.setFont(Theme.messageFont(value, 13));
        a.setEditable(false);
        a.setOpaque(false);
        a.setBorder(null);
        a.setForeground(Theme.TEXT);
        return a;
    }

    public JScrollPane scroll(Component c) {
        JScrollPane s = new JScrollPane(c);
        s.setBorder(null);
        s.setOpaque(false);
        s.getViewport().setOpaque(false);
        s.setAlignmentX(Component.LEFT_ALIGNMENT);
        s.getVerticalScrollBar().setUnitIncrement(20);
        return s;
    }

    public JComponent avatar(Map<String, Object> user, int size) {
        boolean isGroup = "GROUP".equalsIgnoreCase(str(user, "kind", "type"));
        JPanel panel = new JPanel(new BorderLayout());
        panel.setOpaque(false);
        panel.setPreferredSize(new Dimension(size, size));
        panel.setMaximumSize(new Dimension(size, size));
        panel.add(new Theme.Avatar(name(user), size, bool(user, "online"), isGroup));
        String mid = str(user, "avatarMediaId");
        if (!mid.isBlank() && !isGroup) {
            thumbnails.load(mid, size, icon -> {
                panel.removeAll();
                JLabel image = new JLabel(icon);
                image.setHorizontalAlignment(SwingConstants.CENTER);
                panel.add(image);
                panel.revalidate();
                panel.repaint();
            });
        }
        return panel;
    }

    public JButton photo(String mediaId, String fileName) {
        JButton b = button(fileName.isBlank() ? "Xem ảnh" : "Xem ảnh · " + fileName, () -> media.get().preview(owner, mediaId));
        b.setPreferredSize(new Dimension(205, 205));
        b.setHorizontalTextPosition(SwingConstants.CENTER);
        b.setVerticalTextPosition(SwingConstants.BOTTOM);
        thumbnails.load(mediaId, 180, icon -> {
            b.setIcon(icon);
            b.setText("Xem ảnh");
            b.revalidate();
            b.repaint();
        });
        return b;
    }

    public JPanel titled(String title, Component... actions) {
        JPanel p = new JPanel(new BorderLayout(12, 12));
        p.setOpaque(false);
        p.setBorder(new EmptyBorder(20, 24, 12, 24));
        p.add(label(title, true), BorderLayout.NORTH);
        if (actions.length > 0) p.add(horizontal(actions), BorderLayout.CENTER);
        return p;
    }

    public void showError(Throwable e) {
        if (!SwingUtilities.isEventDispatchThread()) {
            RequestService.invoke(() -> showError(e));
            return;
        }
        JOptionPane.showMessageDialog(owner, RequestService.friendly(e), "Thông báo", JOptionPane.WARNING_MESSAGE);
    }

    public void info(String s) {
        JOptionPane.showMessageDialog(owner, s, "SafeChat", JOptionPane.INFORMATION_MESSAGE);
    }

    public boolean confirm(String s) {
        return JOptionPane.showConfirmDialog(owner, s, "Xác nhận", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION;
    }

    public JDialog dialog(String title, int width, int height) {
        JDialog d = new JDialog(owner, title, Dialog.ModalityType.MODELESS);
        d.setSize(width, height);
        d.setLocationRelativeTo(owner);
        ((JComponent) d.getContentPane()).setBorder(new EmptyBorder(18, 20, 18, 20));
        d.getContentPane().setBackground(Theme.SURFACE);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        return d;
    }

    public void addField(JPanel p, String name, Component input) {
        if (input instanceof JTextField field) {
            Theme.styleInput(field);
        } else if (input instanceof JComboBox<?>) {
            input.setPreferredSize(new Dimension(input.getPreferredSize().width, Theme.CONTROL_HEIGHT));
            input.setFont(Theme.body());
        }
        JPanel row = new JPanel(new BorderLayout(4, 4));
        row.setOpaque(false);
        row.setBorder(new EmptyBorder(3, 0, 5, 0));
        JLabel lbl = label(name, false);
        lbl.setFont(Theme.font(Font.BOLD, 12));
        lbl.setForeground(Theme.TEXT);
        row.add(lbl, BorderLayout.NORTH);
        row.add(input, BorderLayout.CENTER);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        p.add(row);
    }

    public JButton currentActionSource() { return currentActionSource; }
}
