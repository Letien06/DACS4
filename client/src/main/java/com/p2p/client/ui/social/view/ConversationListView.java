package com.p2p.client.ui.social.view;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.component.PagedListPanel;
import com.p2p.client.ui.AppIcon;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.name;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.of;
import static com.p2p.client.ui.social.Values.rows;
import static com.p2p.client.ui.social.Values.str;

/** Conversation rail, search, pagination and invitations. Ignore obsolete page responses. */
public final class ConversationListView {
    private final SocialWindow app;

    public ConversationListView(SocialWindow app) {
        this.app = app;
        conversationRefreshTimer.setRepeats(false);
    }

    /** Persistent conversation rail shown beside the chat content on the desktop shell. */
    private JPanel conversationRail;
    private JPanel conversationItems;
    private JTextField conversationSearch;
    private List<Map<String, Object>> conversationCache = new ArrayList<>();
    private long conversationRailGeneration;
    private String conversationFilter = "ALL";
    private String conversationCursor;
    private JButton conversationLoadMore;
    private final javax.swing.Timer conversationRefreshTimer = new javax.swing.Timer(350, e -> refreshConversationRail());

    public JPanel buildConversationRail() {
        JPanel rail = new JPanel(new BorderLayout(0, 10));
        rail.setPreferredSize(new Dimension(304, 600));
        rail.setBackground(Theme.SURFACE);
        rail.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 0, 1, Theme.BORDER),
                new EmptyBorder(16, 14, 12, 14)
        ));

        // Header
        JPanel header = new JPanel(new BorderLayout(8, 8));
        header.setOpaque(false);
        JLabel title = new JLabel("Tin nhắn");
        title.setFont(Theme.font(Font.BOLD, 18));
        title.setForeground(Theme.TEXT);
        header.add(title, BorderLayout.WEST);

        JButton create = Theme.ghostButton("");
        create.setIcon(new AppIcon(AppIcon.Type.PLUS, Theme.TEXT_SECONDARY, 16));
        create.setToolTipText("Tạo nhóm mới");
        create.getAccessibleContext().setAccessibleName("Tạo nhóm mới");
        create.addActionListener(e -> app.groups().createGroup());
        header.add(create, BorderLayout.EAST);

        // Ô tìm kiếm hiện đại
        conversationSearch = new JTextField();
        conversationSearch.putClientProperty("JTextField.placeholderText", "Tìm cuộc trò chuyện");
        conversationSearch.getAccessibleContext().setAccessibleName("Tìm cuộc trò chuyện");
        Theme.styleInput(conversationSearch);
        conversationSearch.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { renderConversationRail(); }
            public void removeUpdate(DocumentEvent e) { renderConversationRail(); }
            public void changedUpdate(DocumentEvent e) { renderConversationRail(); }
        });

        // Filter Bar dạng segment buttons
        JPanel filterBar = new JPanel(new GridLayout(1, 3, 4, 0));
        filterBar.setOpaque(false);
        JButton allBtn = Theme.ghostButton("Tất cả");
        JButton directBtn = Theme.ghostButton("Cá nhân");
        JButton groupBtn = Theme.ghostButton("Nhóm");

        Runnable updateFilterStyle = () -> {
            allBtn.setBackground("ALL".equals(conversationFilter) ? Theme.PRIMARY_SOFT : Theme.SURFACE_HOVER);
            directBtn.setBackground("DIRECT".equals(conversationFilter) ? Theme.PRIMARY_SOFT : Theme.SURFACE_HOVER);
            groupBtn.setBackground("GROUP".equals(conversationFilter) ? Theme.PRIMARY_SOFT : Theme.SURFACE_HOVER);
            renderConversationRail();
        };

        allBtn.addActionListener(e -> { conversationFilter = "ALL"; updateFilterStyle.run(); });
        directBtn.addActionListener(e -> { conversationFilter = "DIRECT"; updateFilterStyle.run(); });
        groupBtn.addActionListener(e -> { conversationFilter = "GROUP"; updateFilterStyle.run(); });
        allBtn.setBackground(Theme.PRIMARY_SOFT);

        filterBar.add(allBtn);
        filterBar.add(directBtn);
        filterBar.add(groupBtn);

        JPanel topBox = app.ui().vertical();
        topBox.setOpaque(false);
        topBox.add(header);
        topBox.add(Box.createVerticalStrut(10));
        topBox.add(conversationSearch);
        topBox.add(Box.createVerticalStrut(8));
        topBox.add(filterBar);
        rail.add(topBox, BorderLayout.NORTH);

        conversationItems = app.ui().vertical();
        conversationItems.setOpaque(false);
        conversationItems.setBorder(new EmptyBorder(6, 0, 6, 0));

        JPanel listWrap = new JPanel(new BorderLayout());
        listWrap.setOpaque(false);
        listWrap.add(app.ui().scroll(conversationItems), BorderLayout.CENTER);

        conversationLoadMore = Theme.ghostButton("Tải thêm cuộc trò chuyện");
        conversationLoadMore.setVisible(false);
        conversationLoadMore.addActionListener(e -> loadConversationRailMore());
        listWrap.add(conversationLoadMore, BorderLayout.SOUTH);
        rail.add(listWrap, BorderLayout.CENTER);

        conversationRail = rail;
        return rail;
    }

    public void refreshConversationRail() {
        if (conversationRail == null || !app.session().authenticated()) return;
        long token = ++conversationRailGeneration;
        conversationCursor = null;
        conversationCache.clear();
        Map<String, Object> request = of("limit", 50);
        app.requests().query("CONVERSATION_LIST", request, r -> {
            if (token != conversationRailGeneration) return;
            conversationCache.addAll(rows(r.get("items")));
            conversationCursor = str(r, "nextCursor", "cursor");
            if (conversationLoadMore != null) conversationLoadMore.setVisible(!conversationCursor.isBlank());
            renderConversationRail();
        });
    }

    public void loadConversationRailMore() {
        if (conversationRail == null || !app.session().authenticated() || conversationCursor == null || conversationCursor.isBlank()) return;
        long token = ++conversationRailGeneration;
        String cursor = conversationCursor;
        app.requests().query("CONVERSATION_LIST", of("limit", 50, "cursor", cursor), r -> {
            if (token != conversationRailGeneration) return;
            conversationCache.addAll(rows(r.get("items")));
            conversationCursor = str(r, "nextCursor", "cursor");
            if (conversationLoadMore != null) conversationLoadMore.setVisible(!conversationCursor.isBlank());
            renderConversationRail();
        });
    }

    public void invalidateConversationRail() {
        conversationRailGeneration++;
        conversationCursor = null;
        conversationCache.clear();
        if (conversationItems != null) {
            conversationItems.removeAll();
            conversationItems.add(app.ui().label("Đang cập nhật cuộc trò chuyện…", false));
            conversationItems.revalidate();
            conversationItems.repaint();
        }
        conversationRefreshTimer.restart();
    }

    public void resetConversationRail() {
        conversationRailGeneration++;
        conversationCursor = null;
        conversationCache.clear();
        conversationFilter = "ALL";
        conversationRefreshTimer.stop();
        conversationRail = null;
        conversationItems = null;
        conversationSearch = null;
        conversationLoadMore = null;
        app.shell().navigationRail = null;
    }

    public void renderConversationRail() {
        if (conversationItems == null) return;
        conversationItems.removeAll();
        String q = conversationSearch == null ? "" : conversationSearch.getText().trim().toLowerCase();
        int visible = 0;

        for (Map<String, Object> conv : conversationCache) {
            String kind = str(conv, "kind", "type");
            if (!"ALL".equals(conversationFilter) && !conversationFilter.equals(kind)) continue;
            String title = name(conv);
            if (title.isBlank()) title = str(conv, "title", "Cuộc trò chuyện #" + id(conv, "conversation"));
            String preview = str(conv, "latestPreview", "preview", "latest_content");
            Map<String, Object> latest = map(conv.get("latestMessage"));
            if (latest.isEmpty()) latest = map(conv.get("latest"));
            if (preview.isBlank()) preview = str(latest, "content", "body");

            if (!q.isBlank() && !((title + " " + preview).toLowerCase().contains(q))) continue;
            visible++;

            long cid = id(conv, "conversation");
            long unread = num(conv, "unreadCount", "unread");
            String shownTitle = ellipsizeRail(title, 22);
            String shownPreview = ellipsizeRail(preview.isBlank() ? "Chưa có tin nhắn" : preview, 32);
            String timestamp = str(conv, "lastActivityAt", "updatedAt", "latestAt");

            JPanel row = new JPanel(new BorderLayout(10, 0));
            row.setOpaque(true);
            boolean isSelected = cid == app.chat().activeConversation();
            row.setBackground(isSelected ? Theme.PRIMARY_SOFT : Theme.SURFACE);
            row.setBorder(BorderFactory.createCompoundBorder(
                    isSelected ? BorderFactory.createMatteBorder(0, 3, 0, 0, Theme.PRIMARY) : BorderFactory.createEmptyBorder(0, 3, 0, 0),
                    new EmptyBorder(8, 8, 8, 8)
            ));

            row.add(app.ui().avatar(conv, 42), BorderLayout.WEST);

            JPanel copy = new JPanel();
            copy.setOpaque(false);
            copy.setLayout(new BoxLayout(copy, BoxLayout.Y_AXIS));

            // Top row: Title + Time
            JPanel topRow = new JPanel(new BorderLayout());
            topRow.setOpaque(false);
            JLabel n = new JLabel(shownTitle);
            n.setToolTipText(title);
            n.setFont(Theme.font(Font.BOLD, 13));
            n.setForeground(Theme.TEXT);
            topRow.add(n, BorderLayout.WEST);

            if (!timestamp.isBlank()) {
                JLabel t = new JLabel(formatRelativeTime(timestamp));
                t.setForeground(Theme.MUTED);
                t.setFont(Theme.font(Font.PLAIN, 10));
                topRow.add(t, BorderLayout.EAST);
            }
            copy.add(topRow);
            copy.add(Box.createVerticalStrut(3));

            // Bottom row: Preview + Unread pill badge
            JPanel btmRow = new JPanel(new BorderLayout());
            btmRow.setOpaque(false);
            JLabel p = new JLabel(shownPreview);
            p.setToolTipText(preview);
            p.setForeground(Theme.MUTED);
            p.setFont(Theme.messageFont(shownPreview, 12));
            btmRow.add(p, BorderLayout.CENTER);

            if (unread > 0) {
                JComponent unreadBadge = Theme.pill(String.valueOf(unread), Theme.PRIMARY, Theme.ON_PRIMARY);
                btmRow.add(unreadBadge, BorderLayout.EAST);
            }
            copy.add(btmRow);
            row.add(copy, BorderLayout.CENTER);

            row.setFocusable(true);
            row.setToolTipText(title);
            row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            row.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "open-conversation");
            row.getActionMap().put("open-conversation", new AbstractAction() {
                public void actionPerformed(ActionEvent e) { app.chatView().openChat(conv); }
            });

            MouseAdapter click = new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e)) app.chatView().openChat(conv);
                }
                @Override public void mouseEntered(MouseEvent e) {
                    if (cid != app.chat().activeConversation()) row.setBackground(Theme.SURFACE_HOVER);
                }
                @Override public void mouseExited(MouseEvent e) {
                    if (cid != app.chat().activeConversation()) row.setBackground(Theme.SURFACE);
                }
            };
            row.addMouseListener(click);
            for (Component child : new Component[]{row.getComponent(0), copy, n, p}) child.addMouseListener(click);

            conversationItems.add(row);
            conversationItems.add(Box.createVerticalStrut(4));
        }

        if (visible == 0) {
            JPanel emptyBox = app.ui().vertical();
            emptyBox.setOpaque(false);
            emptyBox.setBorder(new EmptyBorder(30, 10, 20, 10));
            JLabel emptyIcon = new JLabel(new AppIcon(AppIcon.Type.CHAT, Theme.MUTED, 36));
            emptyIcon.setAlignmentX(Component.CENTER_ALIGNMENT);
            JLabel emptyText = new JLabel(q.isBlank() ? "Chưa có cuộc trò chuyện" : "Không tìm thấy kết quả");
            emptyText.setFont(Theme.font(Font.PLAIN, 13));
            emptyText.setForeground(Theme.MUTED);
            emptyText.setAlignmentX(Component.CENTER_ALIGNMENT);
            emptyBox.add(emptyIcon);
            emptyBox.add(Box.createVerticalStrut(8));
            emptyBox.add(emptyText);
            conversationItems.add(emptyBox);
        }
        conversationItems.revalidate();
        conversationItems.repaint();
    }

    // Count whole graphemes so an ellipsis cannot split an emoji or a combining mark.
    private static final java.util.regex.Pattern GRAPHEME = java.util.regex.Pattern.compile("\\X");

    private static String ellipsizeRail(String value, int max) {
        if (value == null) return "";
        value = value.replaceAll("\\s+", " ").trim();
        if (value.length() <= max) return value;
        var clusters = GRAPHEME.matcher(value);
        for (int i = 0; i < max; i++) {
            if (!clusters.find()) return value;
        }
        return clusters.end() == value.length() ? value : value.substring(0, clusters.start()) + "…";
    }

    public static String formatRelativeTime(String time) {
        if (time == null || time.isBlank()) return "";
        String value = time.trim();
        try {
            if (value.matches("\\d+")) {
                long epoch = Long.parseLong(value);
                return Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"));
            }
            if (value.length() > 16) return value.substring(11, 16);
        } catch (RuntimeException ignored) {
            // Fall through to the original value when a server timestamp is malformed.
        }
        return value;
    }

    public void showConversations() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(Theme.CHAT_BACKGROUND);

        JPanel welcome = app.ui().vertical();
        welcome.setBorder(new EmptyBorder(60, 40, 60, 40));
        welcome.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel chatBigIcon = new JLabel(new AppIcon(AppIcon.Type.CHAT, Theme.PRIMARY_LIGHT, 56));
        chatBigIcon.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel welcomeTitle = new JLabel("Chào mừng đến với SafeChat");
        welcomeTitle.setFont(Theme.font(Font.BOLD, 22));
        welcomeTitle.setForeground(Theme.TEXT);
        welcomeTitle.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel welcomeDesc = new JLabel("Chọn một cuộc trò chuyện từ danh sách bên trái hoặc tạo nhóm mới để bắt đầu nhắn tin.");
        welcomeDesc.setFont(Theme.font(Font.PLAIN, 13));
        welcomeDesc.setForeground(Theme.MUTED);
        welcomeDesc.setAlignmentX(Component.CENTER_ALIGNMENT);

        JButton newGroupBtn = Theme.primaryButton("＋ Tạo nhóm trò chuyện mới");
        newGroupBtn.setAlignmentX(Component.CENTER_ALIGNMENT);
        newGroupBtn.addActionListener(e -> app.groups().createGroup());

        welcome.add(chatBigIcon);
        welcome.add(Box.createVerticalStrut(16));
        welcome.add(welcomeTitle);
        welcome.add(Box.createVerticalStrut(8));
        welcome.add(welcomeDesc);
        welcome.add(Box.createVerticalStrut(24));
        welcome.add(newGroupBtn);

        PagedListPanel invites = new PagedListPanel(app, "Lời mời vào nhóm", "GROUP_INVITE_LIST", of(), invite -> {
            JPanel c = app.ui().card();
            c.add(app.ui().label(str(invite, "title", "groupTitle") + " · #" + num(invite, "conversationId") + " · " + str(invite, "status"), false));
            JPanel actions = app.ui().horizontal();
            long inviteId = id(invite, "invite");
            if (num(invite, "inviteeId") != id(app.session().currentUser(), "user")) {
                actions.add(app.ui().button("Hủy", () -> app.requests().mutate("GROUP_INVITE_CANCEL", of("inviteId", inviteId), null, r -> showConversations())));
            } else {
                actions.add(app.ui().button("Tham gia", () -> app.requests().mutate("GROUP_INVITE_ACCEPT", of("inviteId", inviteId), null, r -> {
                    app.ui().info("Bạn đã tham gia nhóm!");
                    showConversations();
                })));
                actions.add(app.ui().button("Từ chối", () -> app.requests().mutate("GROUP_INVITE_REJECT", of("inviteId", inviteId), null, r -> showConversations())));
            }
            if (!"PENDING".equals(str(invite, "status"))) app.sessions().disableButtons(actions);
            c.add(actions, BorderLayout.SOUTH);
            return c;
        });

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Trò chuyện", welcome);
        tabs.addTab("Lời mời vào nhóm", invites.panel);
        panel.add(tabs, BorderLayout.CENTER);

        app.setView("conversations", panel, this::showConversations);
        invites.load(true);
        refreshConversationRail();
    }

    public void stopRefresh() { conversationRefreshTimer.stop(); }
    public void scheduleRefresh() { conversationRefreshTimer.restart(); }

    public void setRailVisible(boolean visible) {
        if (conversationRail != null) conversationRail.setVisible(visible);
    }

    public JPanel rail() { return conversationRail; }
    public JPanel items() { return conversationItems; }
    public List<Map<String, Object>> cache() { return java.util.Collections.unmodifiableList(conversationCache); }
    public void replaceCache(List<Map<String, Object>> items) { conversationCache = new ArrayList<>(items); }
}
