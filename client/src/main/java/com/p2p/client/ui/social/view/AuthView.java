package com.p2p.client.ui.social.view;

import com.p2p.client.ui.social.HeroPanel;
import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.util.Arrays;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JSeparator;
import javax.swing.JTextField;
import javax.swing.border.EmptyBorder;

/** Login and registration forms. Network work belongs to SessionController. */
public final class AuthView {
    private final SocialWindow app;

    public AuthView(SocialWindow app) {
        this.app = app;
    }

    public void showAuth(boolean register) {
        app.sessions().prepareAuth();
        app.root().removeAll();

        // Nền tối thanh lịch
        JPanel outer = new JPanel(new GridBagLayout());
        outer.setBackground(Theme.APP_BACKGROUND);
        outer.setBorder(new EmptyBorder(12, 24, 12, 24));

        JPanel card = new JPanel(new BorderLayout(0, 16));
        card.setOpaque(false);
        card.setBorder(new EmptyBorder(28, 32, 24, 32));
        card.setPreferredSize(new Dimension(444, register ? 558 : 530));

        JPanel headerPanel = app.ui().vertical();
        JLabel title = app.ui().label(register ? "Tạo tài khoản" : "Chào mừng trở lại", true);
        title.setFont(Theme.font(Font.BOLD, 24));
        headerPanel.add(title);
        headerPanel.add(Box.createVerticalStrut(4));
        JLabel subtitle = app.ui().label(register ? "Tham gia mạng giao tiếp an toàn SafeChat."
                : "Đăng nhập để tiếp tục cuộc trò chuyện.", false);
        subtitle.setForeground(Theme.TEXT_SECONDARY);
        headerPanel.add(subtitle);
        card.add(headerPanel, BorderLayout.NORTH);

        JPanel fields = app.ui().vertical();
        JTextField hostField = new JTextField(app.session().host());
        JTextField portField = new JTextField(Integer.toString(app.session().port()));
        JTextField user = new JTextField();
        JTextField display = new JTextField();
        JPasswordField password = new JPasswordField();
        JPasswordField confirmPassword = new JPasswordField();

        if (register) {
            JPanel names = new JPanel(new GridLayout(1, 2, 12, 0));
            names.setOpaque(false);
            JPanel usernameField = app.ui().vertical();
            JPanel displayField = app.ui().vertical();
            app.ui().addField(usernameField, "Tên đăng nhập", user);
            app.ui().addField(displayField, "Tên hiển thị", display);
            names.add(usernameField);
            names.add(displayField);
            names.setMaximumSize(new Dimension(Integer.MAX_VALUE, names.getPreferredSize().height));
            fields.add(names);
        } else {
            app.ui().addField(fields, "Tên đăng nhập", user);
        }
        app.ui().addField(fields, "Mật khẩu (10–128 ký tự)", password);
        if (register) app.ui().addField(fields, "Xác nhận mật khẩu", confirmPassword);
        card.add(fields, BorderLayout.CENTER);

        // Footer Actions
        JPanel footer = app.ui().vertical();
        footer.setOpaque(false);
        footer.setBorder(new EmptyBorder(8, 0, 0, 0));

        JLabel stateLabel = new JLabel("Kết nối TCP/UDP · Mật khẩu không lưu");
        stateLabel.setFont(Theme.font(Font.PLAIN, 11));
        stateLabel.setForeground(Theme.MUTED);
        stateLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        JButton submit = Theme.primaryButton(register ? "Tạo tài khoản" : "Đăng nhập");
        submit.setFont(Theme.font(Font.BOLD, 14));
        submit.setPreferredSize(new Dimension(submit.getPreferredSize().width, 42));
        submit.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        submit.setAlignmentX(Component.LEFT_ALIGNMENT);

        submit.addActionListener(e -> {
            char[] secret = password.getPassword(), repeat = confirmPassword.getPassword();
            if (hostField.getText().trim().isEmpty() || user.getText().trim().isEmpty() || secret.length < 10 || secret.length > 128) {
                Arrays.fill(secret, '\0'); Arrays.fill(repeat, '\0');
                app.ui().info("Vui lòng nhập địa chỉ IP máy chủ, tên đăng nhập và mật khẩu từ 10 - 128 ký tự.");
                return;
            }
            if (register && (!Arrays.equals(secret, repeat) || display.getText().isBlank())) {
                Arrays.fill(secret, '\0'); Arrays.fill(repeat, '\0');
                app.ui().info("Vui lòng nhập tên hiển thị và mật khẩu xác nhận phải trùng khớp.");
                return;
            }
            Arrays.fill(repeat, '\0');
            String username = user.getText().trim();
            String name = display.getText().trim();
            String serverHost = hostField.getText().trim();
            int serverPort;
            try {
                serverPort = parseTcpPort(portField.getText());
            } catch (NumberFormatException ex) {
                Arrays.fill(secret, '\0');
                app.ui().info("Cổng TCP cần nằm trong khoảng 1–65535.");
                portField.requestFocusInWindow();
                return;
            }

            submit.setEnabled(false);
            stateLabel.setText("⏳ Đang kết nối TCP và xác thực tài khoản...");
            app.sessions().authenticate(register, username, name, secret, serverHost, serverPort, error -> {
                password.setText("");
                confirmPassword.setText("");
                submit.setEnabled(true);
                if (error != null) {
                    stateLabel.setText("❌ Không thể kết nối · Hãy kiểm tra lại");
                    app.ui().showError(error);
                }
            });
        });

        JButton switchMode = Theme.ghostButton(register ? "Đã có tài khoản? Đăng nhập ngay" : "Chưa có tài khoản? Đăng ký ngay");
        switchMode.setFont(Theme.font(Font.PLAIN, 13));
        switchMode.setPreferredSize(new Dimension(switchMode.getPreferredSize().width, 36));
        switchMode.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        switchMode.setAlignmentX(Component.LEFT_ALIGNMENT);
        switchMode.addActionListener(e -> {
            String enteredHost = hostField.getText().trim();
            if (!enteredHost.isEmpty()) app.session().setHost(enteredHost);
            try {
                app.session().setPort(parseTcpPort(portField.getText()));
            } catch (NumberFormatException ignored) {
                // Keep the last valid port when changing forms.
            }
            showAuth(!register);
        });

        footer.add(submit);
        footer.add(Box.createVerticalStrut(8));
        footer.add(switchMode);
        footer.add(Box.createVerticalStrut(8));
        footer.add(new JSeparator());
        footer.add(Box.createVerticalStrut(8));
        JLabel connectionHeading = app.ui().label("Kết nối máy chủ", false);
        connectionHeading.setFont(Theme.small());
        footer.add(connectionHeading);
        JPanel endpoint = new JPanel(new BorderLayout(10, 0));
        endpoint.setOpaque(false);
        JPanel hostColumn = app.ui().vertical();
        JPanel portColumn = app.ui().vertical();
        app.ui().addField(hostColumn, "Máy chủ", hostField);
        app.ui().addField(portColumn, "Cổng TCP", portField);
        portColumn.setPreferredSize(new Dimension(84, portColumn.getPreferredSize().height));
        endpoint.add(hostColumn, BorderLayout.CENTER);
        endpoint.add(portColumn, BorderLayout.EAST);
        endpoint.setAlignmentX(Component.LEFT_ALIGNMENT);
        endpoint.setMaximumSize(new Dimension(Integer.MAX_VALUE, endpoint.getPreferredSize().height));
        footer.add(endpoint);
        footer.add(stateLabel);
        card.add(footer, BorderLayout.SOUTH);

        GridBagConstraints gc = new GridBagConstraints();
        gc.gridx = 0; gc.gridy = 0;
        gc.anchor = GridBagConstraints.CENTER;
        gc.fill = GridBagConstraints.NONE;
        gc.weightx = 1; gc.weighty = 1;
        outer.add(card, gc);

        app.root().add(new HeroPanel("Trò chuyện và kết nối\ntrên máy chủ của bạn.",
                "Nhắn tin, gọi thoại, gọi video và gửi tệp với cảnh báo ảnh AI."), BorderLayout.WEST);
        app.root().add(outer, BorderLayout.CENTER);
        app.root().revalidate();
        app.root().repaint();
        app.getRootPane().setDefaultButton(submit);
    }

    private static int parseTcpPort(String input) {
        int value = Integer.parseInt(input.trim());
        if (value < 1 || value > 65535) throw new NumberFormatException("TCP port out of range");
        return value;
    }
}
