package com.p2p.client.ui.social.view;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.component.PagedListPanel;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.border.EmptyBorder;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.name;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.of;
import static com.p2p.client.ui.social.Values.str;

/** Account settings, avatar upload and the list of blocked users. */
public final class SettingsView {
    private final SocialWindow app;

    public SettingsView(SocialWindow app) {
        this.app = app;
    }

    void showSettings() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(Theme.CHAT_BACKGROUND);
        panel.add(app.ui().titled("Hồ sơ & cài đặt"), BorderLayout.NORTH);
        JTabbedPane tabs = new JTabbedPane();
        panel.add(tabs, BorderLayout.CENTER);

        JPanel settings = app.ui().vertical();
        settings.setBorder(new EmptyBorder(16, 24, 20, 24));
        JTextField nameField = new JTextField(name(app.session().currentUser()));
        JTextArea bio = app.ui().text(str(app.session().currentUser(), "bio"), 4);
        app.ui().addField(settings, "Tên hiển thị", nameField);
        app.ui().addField(settings, "Tiểu sử", app.ui().scroll(bio));
        JLabel version = app.ui().label("Đang tải hồ sơ…", false);
        settings.add(version);
        Map<String, Object> profile = new LinkedHashMap<>(app.session().currentUser());
        nameField.setEnabled(false);
        bio.setEnabled(false);

        JButton save = Theme.primaryButton("Lưu hồ sơ");
        save.addActionListener(e -> app.requests().mutate("PROFILE_UPDATE", of("displayName", nameField.getText(), "bio", bio.getText(), "expectedVersion", num(profile, "version")), save, r -> {
            Map<String, Object> u = map(r.get("profile"));
            if (u.isEmpty()) u = r;
            app.shell().updateSelf(u);
            showSettings();
        }));

        settings.add(app.ui().horizontal(save, app.ui().button("Đổi ảnh đại diện", () -> {
            JFileChooser c = new JFileChooser();
            if (c.showOpenDialog(app) == JFileChooser.APPROVE_OPTION) {
                app.media().upload(app, c.getSelectedFile().toPath(), "AVATAR", mid ->
                        app.requests().mutate("AVATAR_SET", of("mediaId", mid, "expectedVersion", num(profile, "version")), null, r -> showSettings()));
            }
        }), app.ui().button("Xem hồ sơ của tôi", () -> app.profile().showProfile(id(app.session().currentUser(), "user")))));

        settings.add(Box.createVerticalStrut(24));
        settings.add(app.ui().label("Đổi mật khẩu", true));
        JPasswordField old = new JPasswordField(), next = new JPasswordField(), repeat = new JPasswordField();
        app.ui().addField(settings, "Mật khẩu hiện tại", old);
        app.ui().addField(settings, "Mật khẩu mới (10 - 128 ký tự)", next);
        app.ui().addField(settings, "Xác nhận mật khẩu mới", repeat);

        JButton change = Theme.primaryButton("Đổi mật khẩu");
        change.addActionListener(e -> {
            char[] a = old.getPassword(), b = next.getPassword(), c = repeat.getPassword();
            if (b.length < 10 || b.length > 128 || !Arrays.equals(b, c)) {
                Arrays.fill(a, '\0'); Arrays.fill(b, '\0'); Arrays.fill(c, '\0');
                app.ui().info("Mật khẩu mới từ 10 - 128 ký tự và phải khớp với xác nhận.");
                return;
            }
            Map<String, Object> payload = of("currentPassword", new String(a), "newPassword", new String(b));
            Arrays.fill(a, '\0'); Arrays.fill(b, '\0'); Arrays.fill(c, '\0');
            old.setText(""); next.setText(""); repeat.setText("");
            app.requests().command("AUTH_PASSWORD_CHANGE", payload, null, change, r -> {
                app.sessions().clearSession();
                app.auth().showAuth(false);
                app.ui().info("Đã đổi mật khẩu thành công! Vui lòng đăng nhập lại.");
            }, false);
        });
        settings.add(app.ui().horizontal(change));
        tabs.addTab("Hồ sơ & bảo mật", app.ui().scroll(settings));

        PagedListPanel blocked = new PagedListPanel(app, "Người đã chặn", "BLOCK_LIST", of(), u -> {
            JPanel c = app.ui().card();
            c.add(app.ui().label(name(u), false), BorderLayout.WEST);
            c.add(app.ui().button("Bỏ chặn", () -> app.people().block(id(u, "user"), false)), BorderLayout.EAST);
            return c;
        });
        tabs.addTab("Đã chặn", blocked.panel);

        app.setView("settings", panel, this::showSettings);
        long token = app.generation();
        app.requests().query("PROFILE_GET", of("targetUserId", id(app.session().currentUser(), "user")), r -> {
            if (token != app.generation()) return;
            Map<String, Object> u = map(r.get("profile"));
            if (u.isEmpty()) u = r;
            profile.clear();
            profile.putAll(u);
            app.shell().updateSelf(u);
            nameField.setText(name(u));
            bio.setText(str(u, "bio"));
            version.setText("Phiên bản hồ sơ " + num(u, "version"));
            nameField.setEnabled(true);
            bio.setEnabled(true);
        });
        blocked.load(true);
    }
}
