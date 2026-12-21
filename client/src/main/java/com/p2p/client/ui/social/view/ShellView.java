package com.p2p.client.ui.social.view;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.AppIcon;
import com.p2p.client.ui.NavItem;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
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
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.border.EmptyBorder;
import static com.p2p.client.ui.social.Values.name;
import static com.p2p.client.ui.social.Values.of;
import static com.p2p.client.ui.social.Values.str;

/** Desktop navigation, account header, keyboard shortcuts and responsive layout. */
public final class ShellView {
    private final SocialWindow app;

    public ShellView(SocialWindow app) {
        this.app = app;
    }

    private final JLabel connection = new JLabel("Chưa kết nối");
    private final JLabel identity = new JLabel();
    private JPanel ownAvatarHolder;
    private NavItem notificationNav;

    JPanel navigationRail;
    private final Map<String, NavItem> navigationItems = new LinkedHashMap<>();
    private JPanel accountText;
    private JLabel sidebarBrand;

    public void showMain() {
        app.root().removeAll();

        // 2.1. Thanh điều hướng bên trái (Navigation Rail)
        JPanel sidebar = app.ui().vertical();
        navigationRail = sidebar;
        sidebar.setPreferredSize(new Dimension(Theme.SIDEBAR_WIDTH, 600));
        navigationItems.clear();
        sidebar.setBackground(Theme.NAV_BACKGROUND);
        sidebar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 0, 1, Theme.BORDER),
                new EmptyBorder(22, 14, 18, 14)
        ));

        // Brand & User Profile
        JPanel brandBadge = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        brandBadge.setOpaque(false);
        brandBadge.add(new JLabel(new AppIcon(AppIcon.Type.SHIELD, Theme.PRIMARY, 22)));
        JLabel brandName = new JLabel("SafeChat");
        sidebarBrand = brandName;
        brandName.setFont(Theme.font(Font.BOLD, 17));
        brandName.setForeground(Theme.TEXT);
        brandBadge.add(brandName);
        sidebar.add(brandBadge);
        sidebar.add(Box.createVerticalStrut(16));

        ownAvatarHolder = (JPanel) app.ui().avatar(app.session().currentUser(), 44);
        JPanel userRow = new JPanel(new BorderLayout(10, 0));
        userRow.setOpaque(false);
        userRow.add(ownAvatarHolder, BorderLayout.WEST);

        JPanel identityBox = new JPanel();
        identityBox.setOpaque(false);
        identityBox.setLayout(new BoxLayout(identityBox, BoxLayout.Y_AXIS));
        identity.setText(name(app.session().currentUser()));
        identity.setFont(Theme.font(Font.BOLD, 13));
        identity.setForeground(Theme.TEXT);
        identity.putClientProperty("html.disable", true);
        accountText = identityBox;
        JLabel roleLabel = new JLabel("ADMIN".equals(str(app.session().currentUser(), "role")) ? "Quản trị viên" : "Tài khoản");
        roleLabel.setFont(Theme.font(Font.BOLD, 10));
        roleLabel.setForeground(Theme.ONLINE);
        identityBox.add(identity);
        identityBox.add(Box.createVerticalStrut(2));
        identityBox.add(roleLabel);
        userRow.add(identityBox, BorderLayout.CENTER);

        sidebar.add(createNavBtn("people", "Bạn bè & tìm người", AppIcon.Type.PEOPLE, app.people()::showPeople));
        sidebar.add(Box.createVerticalStrut(12));
        sidebar.add(createNavBtn("conversations", "Tin nhắn & nhóm", AppIcon.Type.CHAT, app.conversations()::showConversations));
        sidebar.add(Box.createVerticalStrut(12));
        notificationNav = createNavBtn("notifications", "Thông báo", AppIcon.Type.NOTIFICATION, app.notifications()::showNotifications);
        sidebar.add(notificationNav);
        sidebar.add(createNavBtn("settings", "Hồ sơ & cài đặt", AppIcon.Type.SETTINGS, app.settings()::showSettings));
        sidebar.add(createNavBtn("moderation", "Cảnh báo ảnh", AppIcon.Type.WARNING, () -> app.ui().info(
                "Chính sách kiểm duyệt hình ảnh SafeChat:\n\n" +
                "• Mọi hình ảnh gửi qua hệ thống được kiểm tra an toàn bằng AI trên máy chủ.\n" +
                "• Ảnh có dấu hiệu bạo lực (WARNING) yêu cầu xác nhận trước khi xem/tải.\n" +
                "• Ảnh bạo lực nghiêm trọng (BLOCKED) sẽ bị chặn hoàn toàn để bảo vệ người dùng.\n" +
                "• Tin nhắn văn bản và tệp thông thường vẫn hoạt động bình thường khi AI bận.")));

        if ("ADMIN".equals(str(app.session().currentUser(), "role"))) {
            sidebar.add(createNavBtn("admin", "Quản trị", AppIcon.Type.SHIELD, app.admin()::showAdmin));
        }

        sidebar.add(Box.createVerticalGlue());
        sidebar.add(createNavBtn("uploads", "Tiếp tục tải tệp", AppIcon.Type.DOWNLOAD, () -> app.media().resumeUploads(app)));
        sidebar.add(Box.createVerticalStrut(8));
        sidebar.add(userRow);
        sidebar.add(Box.createVerticalStrut(4));
        sidebar.add(createNavBtn("logout", "Đăng xuất", AppIcon.Type.LOGOUT, app.sessions()::logout));
        bindNavigationShortcuts();

        // Footer Bar
        JPanel footer = new JPanel(new BorderLayout(8, 0));
        footer.setBackground(Theme.SURFACE);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER),
                new EmptyBorder(3, 16, 3, 10)
        ));
        showConnectedStatus();
        connection.setFont(Theme.small());
        connection.setIconTextGap(8);

        JPanel footerActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        footerActions.setOpaque(false);
        JButton syncBtn = Theme.ghostButton("Đồng bộ");
        syncBtn.setFont(Theme.small());
        syncBtn.setIcon(new AppIcon(AppIcon.Type.REFRESH, Theme.TEXT_SECONDARY, 13));
        syncBtn.addActionListener(e -> app.requests().query("STATE_SYNC", of("limit", 20), r -> {
            app.conversations().refreshConversationRail();
            app.refreshCurrent();
            app.events().refreshCount();
        }));
        JButton reconnectBtn = Theme.ghostButton("Đăng nhập lại");
        reconnectBtn.setFont(Theme.font(Font.PLAIN, 12));
        reconnectBtn.addActionListener(e -> {
            app.session().invalidateReconnect();
            if (app.session().client() != null) app.session().client().close();
            app.auth().showAuth(false);
        });
        footerActions.add(syncBtn);
        footerActions.add(reconnectBtn);
        footer.add(connection, BorderLayout.WEST);
        footer.add(footerActions, BorderLayout.EAST);

        // Center: Conversation Rail (West) + Chat Body (Center)
        app.conversations().buildConversationRail();
        JPanel center = new JPanel(new BorderLayout());
        center.setOpaque(false);
        center.add(app.conversations().rail(), BorderLayout.WEST);
        center.add(app.body(), BorderLayout.CENTER);

        app.root().add(sidebar, BorderLayout.WEST);
        JPanel main = new JPanel(new BorderLayout());
        main.setOpaque(false);
        main.add(center, BorderLayout.CENTER);
        main.add(footer, BorderLayout.SOUTH);
        app.root().add(main, BorderLayout.CENTER);

        app.root().revalidate();
        app.root().repaint();
        app.getRootPane().setDefaultButton(null);
        app.events().startCountRefresh();
        app.events().refreshCount();
        app.conversations().refreshConversationRail();
        adaptShell();
    }

    private void showConnectedStatus() {
        connection.setText("Đã kết nối TCP/UDP · " + app.session().host() + ":" + app.session().port());
        connection.setForeground(Theme.TEXT_SECONDARY);
        connection.setIcon(new AppIcon(AppIcon.Type.DOT, Theme.ONLINE, 10));
    }

    private NavItem createNavBtn(String key, String text, AppIcon.Type icon, Runnable action) {
        NavItem button = new NavItem(text, icon);
        button.addActionListener(e -> app.ui().runAction(button, action));
        navigationItems.put(key, button);
        return button;
    }

    private void bindNavigationShortcuts() {
        String[] keys = {"people", "conversations", "notifications", "settings", "moderation", "admin"};
        for (int index = 0; index < keys.length; index++) {
            String key = keys[index];
            String action = "navigate-" + key;
            app.root().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                    .put(KeyStroke.getKeyStroke(KeyEvent.VK_1 + index, InputEvent.CTRL_DOWN_MASK), action);
            app.root().getActionMap().put(action, new AbstractAction() {
                @Override public void actionPerformed(ActionEvent event) {
                    NavItem item = navigationItems.get(key);
                    if (app.session().authenticated() && item != null && item.isEnabled()) item.doClick();
                }
            });
        }
    }

    public void adaptShell() {
        if (navigationRail == null || !app.session().authenticated()) return;
        boolean compact = app.getWidth() < 1070;
        navigationRail.setPreferredSize(new Dimension(compact ? 72 : Theme.SIDEBAR_WIDTH, 600));
        navigationRail.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 0, 1, Theme.BORDER),
                new EmptyBorder(20, compact ? 8 : 12, 16, compact ? 8 : 12)
        ));
        accountText.setVisible(!compact);
        sidebarBrand.setVisible(!compact);
        navigationItems.values().forEach(item -> item.setCompact(compact));
        if (app.conversations().rail() != null) {
            app.conversations().rail().setPreferredSize(new Dimension(app.getWidth() < 1150 ? 264 : 304, 600));
        }
        app.root().revalidate();
    }

    public void updateSelf(Map<String, Object> profile) {
        app.session().updateProfile(profile);
        identity.setText(name(app.session().currentUser()));
        if (ownAvatarHolder != null) {
            ownAvatarHolder.removeAll();
            ownAvatarHolder.add(app.ui().avatar(app.session().currentUser(), 44));
            ownAvatarHolder.revalidate();
            ownAvatarHolder.repaint();
        }
    }

    public void selectNavigation(String view) {
        navigationItems.forEach((key, item) -> item.setActive(key.equals(view)));
    }

    public JLabel connection() { return connection; }
    public boolean hasNotificationNav() { return notificationNav != null; }
    public void setNotificationBadge(int count) { notificationNav.setBadge(count); }
}
