package com.p2p.client.ui.social.view;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.controller.MessageController;
import com.p2p.client.ui.AppIcon;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import static com.p2p.client.ui.social.Values.bool;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.name;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.of;
import static com.p2p.client.ui.social.Values.str;

/** Conversation header, composer and chat actions. MessageController owns delivery and retries. */
public final class ChatView implements MessageController.Output {
    private final SocialWindow app;

    public ChatView(SocialWindow app) {
        this.app = app;
        typingExpiry.setRepeats(false);
    }

    @Override public void renderMessages(boolean scroll) { app.renderer().renderMessages(scroll); }
    @Override public void clearInput() { chatInput.setText(""); }
    @Override public void info(String message) { app.ui().info(message); }
    @Override public boolean isActive() { return app.isActive(); }

    private JPanel chatMessages;
    private JScrollPane chatScroll;

    private JLabel typingLabel;
    private JTextArea chatInput;
    private JButton sendButton;
    private final javax.swing.Timer typingExpiry = new javax.swing.Timer(5000, e -> {
        if (typingLabel != null) typingLabel.setText(" ");
    });

    public void showTyping(boolean typing, long remaining) {
        if (typingLabel == null) return;
        if (typing && remaining > 0) {
            typingLabel.setText("✍️ Bạn cùng trò chuyện đang nhập...");
            typingExpiry.setInitialDelay((int) Math.min(5000, remaining));
            typingExpiry.restart();
        } else {
            typingLabel.setText(" ");
            typingExpiry.stop();
        }
    }

    public void disableComposer() {
        if (chatInput != null) chatInput.setEnabled(false);
        if (sendButton != null) sendButton.setEnabled(false);
        if (typingLabel != null) typingLabel.setText(" ");
    }

    public void showAccessCheck() {
        chatMessages.removeAll();
        chatMessages.add(app.ui().label("Đang kiểm tra quyền truy cập cuộc trò chuyện…", false));
        chatMessages.revalidate();
        chatMessages.repaint();
        chatInput.setEnabled(false);
        if (sendButton != null) sendButton.setEnabled(false);
    }

    public void openChat(Map<String, Object> conv) {
        long cid = id(conv, "conversation");
        if (cid == 0) {
            app.ui().showError(new IllegalArgumentException("Máy chủ chưa trả về conversationId"));
            return;
        }

        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(Theme.CHAT_BACKGROUND);

        // 4.1. Header cuộc trò chuyện
        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setBackground(Theme.APP_BACKGROUND);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER),
                new EmptyBorder(16, 24, 12, 24)
        ));

        JPanel headerLeft = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        headerLeft.setOpaque(false);
        headerLeft.add(app.ui().avatar(conv, 40));

        JPanel headerInfo = new JPanel();
        headerInfo.setOpaque(false);
        headerInfo.setLayout(new BoxLayout(headerInfo, BoxLayout.Y_AXIS));

        JLabel titleLabel = new JLabel(name(conv));
        titleLabel.setFont(Theme.title());
        titleLabel.putClientProperty("html.disable", Boolean.TRUE);
        titleLabel.setForeground(Theme.TEXT);

        boolean isGroup = "GROUP".equalsIgnoreCase(str(conv, "type", "kind"));
        JLabel subtitleLabel = new JLabel(isGroup ? "Nhóm trò chuyện" : (bool(conv, "online") ? "● Đang hoạt động" : "○ Không hoạt động"));
        subtitleLabel.setFont(Theme.font(Font.PLAIN, 11));
        subtitleLabel.setForeground(isGroup ? Theme.PRIMARY_LIGHT : (bool(conv, "online") ? Theme.ONLINE : Theme.MUTED));

        headerInfo.add(titleLabel);
        headerInfo.add(Box.createVerticalStrut(2));
        headerInfo.add(subtitleLabel);
        headerLeft.add(headerInfo);
        header.add(headerLeft, BorderLayout.WEST);

        // 4.2. Info Drawer (Side panel bên phải)
        JPanel infoPanel = new JPanel(new BorderLayout(8, 8));
        infoPanel.setBorder(new EmptyBorder(20, 16, 18, 16));
        infoPanel.setPreferredSize(new Dimension(280, 0));
        infoPanel.setBackground(Theme.NAV_BACKGROUND);
        infoPanel.setVisible(false);

        JPanel infoContent = app.ui().vertical();
        infoContent.setOpaque(false);
        JLabel infoTitle = app.ui().label("Thông tin cuộc trò chuyện", true);
        infoTitle.setFont(Theme.font(Font.BOLD, 16));
        infoContent.add(infoTitle);
        infoContent.add(Box.createVerticalStrut(14));

        JPanel avatarCenter = new JPanel(new FlowLayout(FlowLayout.CENTER));
        avatarCenter.setOpaque(false);
        avatarCenter.add(app.ui().avatar(conv, 64));
        infoContent.add(avatarCenter);
        infoContent.add(Box.createVerticalStrut(8));

        JLabel infoName = new JLabel(name(conv), SwingConstants.CENTER);
        infoName.setFont(Theme.font(Font.BOLD, 15));
        infoName.setForeground(Theme.TEXT);
        infoName.setAlignmentX(Component.CENTER_ALIGNMENT);
        infoContent.add(infoName);
        infoContent.add(Box.createVerticalStrut(14));

        infoContent.add(app.ui().label("Loại: " + (isGroup ? "Nhóm chat" : "Trò chuyện trực tiếp"), false));
        infoContent.add(Box.createVerticalStrut(4));
        infoContent.add(app.ui().label("Mã hội thoại: #" + cid, false));
        infoContent.add(Box.createVerticalStrut(12));

        if (isGroup) {
            JButton groupMgmt = Theme.ghostButton("👥 Quản lý thành viên nhóm");
            groupMgmt.setAlignmentX(Component.LEFT_ALIGNMENT);
            groupMgmt.addActionListener(e -> app.groups().groupInfo(conv));
            infoContent.add(groupMgmt);
        }

        JButton closeInfo = Theme.ghostButton("✕ Đóng");
        closeInfo.addActionListener(e -> {
            infoPanel.setVisible(false);
            panel.revalidate();
        });
        infoPanel.add(infoContent, BorderLayout.CENTER);
        infoPanel.add(closeInfo, BorderLayout.SOUTH);

        // Header Actions
        JPanel headerActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        headerActions.setOpaque(false);
        JButton historyBtn = Theme.ghostButton("Tải lịch sử cũ");
        historyBtn.setToolTipText("Tải thêm tin nhắn cũ");
        historyBtn.addActionListener(e -> app.messaging().loadHistory(true));

        JButton infoToggle = Theme.iconButton(new AppIcon(AppIcon.Type.INFO, Theme.TEXT, 18), "Thông tin cuộc trò chuyện", false);
        infoToggle.addActionListener(e -> {
            infoPanel.setVisible(!infoPanel.isVisible());
            panel.revalidate();
            panel.repaint();
        });

        long peerId = num(conv, "otherUserId");
        if (!isGroup && peerId > 0 && !Boolean.FALSE.equals(conv.get("canSend"))
                && !Boolean.FALSE.equals(conv.get("active"))) {
            JButton voiceCall = Theme.ghostButton("Gọi thoại");
            voiceCall.setIcon(new AppIcon(AppIcon.Type.CALL, Theme.TEXT_SECONDARY, 15));
            voiceCall.addActionListener(e -> app.calls().start(cid, peerId, name(conv), false));
            headerActions.add(voiceCall);

            JButton videoCall = Theme.ghostButton("Gọi video");
            videoCall.setIcon(new AppIcon(AppIcon.Type.VIDEO, Theme.PRIMARY, 15));
            videoCall.addActionListener(e -> app.calls().start(cid, peerId, name(conv), true));
            headerActions.add(videoCall);
        }
        headerActions.add(historyBtn);
        if (isGroup) {
            JButton grpBtn = Theme.ghostButton("Thành viên");
            grpBtn.addActionListener(e -> app.groups().groupInfo(conv));
            headerActions.add(grpBtn);
        }
        headerActions.add(infoToggle);
        header.add(headerActions, BorderLayout.EAST);

        // Typing Label Indicator
        typingLabel = new JLabel(" ");
        typingLabel.setFont(Theme.font(Font.ITALIC, 12));
        typingLabel.setForeground(Theme.INFO);
        typingLabel.setBorder(new EmptyBorder(2, 24, 4, 24));

        JPanel headerWrap = new JPanel(new BorderLayout());
        headerWrap.setOpaque(false);
        headerWrap.add(header, BorderLayout.CENTER);
        headerWrap.add(typingLabel, BorderLayout.SOUTH);

        // 4.3. Message List
        JPanel list = app.ui().vertical();
        list.setOpaque(false);
        list.setBorder(new EmptyBorder(16, 24, 16, 24));
        attachMessageList(list, app.ui().scroll(list));
        chatScroll.setBackground(Theme.CHAT_BACKGROUND);
        chatScroll.getViewport().setBackground(Theme.CHAT_BACKGROUND);

        // 4.4. Composer
        chatInput = new JTextArea("", 3, 35);
        chatInput.setLineWrap(true);
        chatInput.setWrapStyleWord(true);
        chatInput.setFont(Theme.messageFont(Font.PLAIN, 13));
        chatInput.setBackground(Theme.SURFACE);
        chatInput.setForeground(Theme.TEXT);
        chatInput.setCaretColor(Theme.TEXT);
        chatInput.setBorder(new EmptyBorder(8, 12, 8, 12));
        chatInput.getAccessibleContext().setAccessibleName("Nhập tin nhắn");
        chatInput.putClientProperty("JTextField.placeholderText", "Nhập tin nhắn · Enter để gửi, Shift+Enter xuống dòng");

        sendButton = Theme.primaryButton("Gửi");
        sendButton.setIcon(new AppIcon(AppIcon.Type.SEND, Theme.ON_PRIMARY, 15));
        sendButton.setIconTextGap(8);
        sendButton.setEnabled(false);
        sendButton.addActionListener(e -> app.messaging().sendMessage(cid, null, chatInput.getText()));

        // Tự động vô hiệu hóa nút gửi khi text rỗng
        chatInput.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { checkText(); typing(); }
            public void removeUpdate(DocumentEvent e) { checkText(); typing(); }
            public void changedUpdate(DocumentEvent e) { checkText(); typing(); }
            private void checkText() {
                sendButton.setEnabled(!chatInput.getText().trim().isEmpty());
            }
            private void typing() {
                if (app.chat().activeConversation() == cid) {
                    app.sessions().sendTyping(cid, !chatInput.getText().isBlank());
                }
            }
        });

        // Enter gửi, Shift+Enter xuống dòng
        chatInput.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "send-message");
        chatInput.getActionMap().put("send-message", new AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                if (sendButton.isEnabled()) sendButton.doClick();
            }
        });
        chatInput.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK), "insert-break");

        // Nút Emoji Popup
        JButton emojiBtn = Theme.ghostButton("Biểu cảm");
        emojiBtn.setIcon(new AppIcon(AppIcon.Type.EMOJI, Theme.TEXT_SECONDARY, 15));
        emojiBtn.setIconTextGap(8);
        emojiBtn.addActionListener(e -> showEmojiMenu(emojiBtn, chatInput));

        // Nút Đính kèm ảnh / tệp
        JButton attachBtn = Theme.ghostButton("Đính kèm");
        attachBtn.setIcon(new AppIcon(AppIcon.Type.ATTACHMENT, Theme.TEXT_SECONDARY, 15));
        attachBtn.setIconTextGap(8);
        attachBtn.addActionListener(e -> {
            JFileChooser c = new JFileChooser();
            if (c.showOpenDialog(app) != JFileChooser.APPROVE_OPTION) return;
            String caption = chatInput.getText();
            String filename = c.getSelectedFile().getName();
            app.media().upload(app, c.getSelectedFile().toPath(), "CHAT_FILE", mid ->
                    app.messaging().sendMessage(cid, mid, caption.isBlank() ? filename : caption));
        });

        JPanel composerTools = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        composerTools.setOpaque(false);
        composerTools.add(attachBtn);
        composerTools.add(emojiBtn);

        JPanel composerBottom = new JPanel(new BorderLayout());
        composerBottom.setOpaque(false);
        composerBottom.add(composerTools, BorderLayout.WEST);
        composerBottom.add(sendButton, BorderLayout.EAST);

        JPanel composer = new JPanel(new BorderLayout(0, 8));
        composer.setBackground(Theme.APP_BACKGROUND);
        composer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER),
                new EmptyBorder(12, 24, 14, 24)
        ));
        JScrollPane inputFrame = app.ui().scroll(chatInput);
        inputFrame.setPreferredSize(new Dimension(100, 84));
        inputFrame.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        composer.add(inputFrame, BorderLayout.CENTER);
        composer.add(composerBottom, BorderLayout.SOUTH);

        if (Boolean.FALSE.equals(conv.get("canSend")) || Boolean.FALSE.equals(conv.get("active"))) {
            chatInput.setEnabled(false);
            sendButton.setEnabled(false);
            attachBtn.setEnabled(false);
            emojiBtn.setEnabled(false);
            typingLabel.setText("Chỉ đọc lịch sử · Bạn không còn quyền gửi tin nhắn vào cuộc trò chuyện này");
        }

        JPanel chatColumn = new JPanel(new BorderLayout());
        chatColumn.setOpaque(false);
        chatColumn.add(headerWrap, BorderLayout.NORTH);
        chatColumn.add(chatScroll, BorderLayout.CENTER);
        chatColumn.add(composer, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, chatColumn, infoPanel);
        split.setResizeWeight(1.0);
        split.setDividerSize(4);
        split.setContinuousLayout(true);
        split.setBorder(null);
        split.setOpaque(false);
        panel.add(split, BorderLayout.CENTER);

        app.setView("chat", panel, () -> app.messaging().syncChat(cid));
        app.chat().openConversation(cid, conv);
        app.conversations().renderConversationRail();
        app.messaging().loadHistory(false);
    }

    private void showEmojiMenu(Component invoker, JTextArea target) {
        JPopupMenu menu = createEmojiMenu(target);
        menu.show(invoker, 0, -menu.getPreferredSize().height - 5);
    }

    private JPopupMenu createEmojiMenu(JTextArea target) {
        JPopupMenu menu = new JPopupMenu();
        menu.setBackground(Theme.SURFACE);
        menu.setBorder(BorderFactory.createLineBorder(Theme.BORDER, 1));
        String[] emojis = {"😊", "😂", "❤️", "👍", "🔥", "🎉", "👋", "✨", "🚀", "👏", "💡", "🤝", "💯", "🎯", "🌟", "💬"};
        JPanel grid = new JPanel(new GridLayout(2, 8, 4, 4));
        grid.setBackground(Theme.SURFACE);
        grid.setBorder(new EmptyBorder(6, 6, 6, 6));
        for (String emo : emojis) {
            JButton b = new JButton(emo);
            b.setFont(new Font("Segoe UI Emoji", Font.PLAIN, 18));
            b.setFocusPainted(false);
            b.setBackground(Theme.COMPOSER_BACKGROUND);
            b.setBorder(new EmptyBorder(4, 6, 4, 6));
            b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            b.addActionListener(ev -> {
                target.insert(emo, target.getCaretPosition());
                target.requestFocusInWindow();
                menu.setVisible(false);
            });
            grid.add(b);
        }
        menu.add(grid);
        return menu;
    }

    void openDirect(long target) {
        app.requests().mutate("CONVERSATION_DIRECT_GET_OR_CREATE", of("targetUserId", target), null, r -> {
            Map<String, Object> conv = map(r.get("conversation"));
            if (conv.isEmpty()) conv = new LinkedHashMap<>(r);
            conv.putIfAbsent("title", "Trò chuyện với người dùng #" + target);
            conv.putIfAbsent("kind", "DIRECT");
            conv.putIfAbsent("otherUserId", target);
            openChat(conv);
        });
    }

    public JPanel chatMessages() { return chatMessages; }
    public JScrollPane chatScroll() { return chatScroll; }
    public void stopTyping() { typingExpiry.stop(); }

    public void attachMessageList(JPanel list, JScrollPane scroll) {
        chatMessages = list;
        chatScroll = scroll;
    }
}
