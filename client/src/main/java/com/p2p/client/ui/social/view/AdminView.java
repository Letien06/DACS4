package com.p2p.client.ui.social.view;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.component.PagedListPanel;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.util.Map;
import java.util.Set;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.border.EmptyBorder;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.of;
import static com.p2p.client.ui.social.Values.str;
import static com.p2p.client.ui.social.Values.time;

/** Reports, moderation queue and audit log. */
public final class AdminView {
    private final SocialWindow app;

    public AdminView(SocialWindow app) {
        this.app = app;
    }

    void report(String type, long target) {
        JDialog d = app.ui().dialog("Báo cáo nội dung", 510, 370);
        JPanel p = app.ui().vertical();
        JComboBox<String> reason = new JComboBox<>(new String[]{"SPAM", "HARASSMENT", "INAPPROPRIATE", "OTHER"});
        JTextArea description = app.ui().text("", 5);
        p.add(app.ui().label("Báo cáo " + type + " #" + target, true));
        app.ui().addField(p, "Lý do", reason);
        app.ui().addField(p, "Mô tả chi tiết", app.ui().scroll(description));
        JButton submit = Theme.primaryButton("Gửi báo cáo");
        submit.addActionListener(e -> app.requests().mutate("REPORT_CREATE", of("targetType", type, "targetId", target, "reason", reason.getSelectedItem(), "description", description.getText()), submit, r -> {
            d.dispose();
            app.ui().info("Đã ghi nhận báo cáo của bạn. Quản trị viên sẽ xem xét.");
        }));
        p.add(app.ui().horizontal(submit, app.ui().button("Đóng", d::dispose)));
        d.add(p);
        d.setVisible(true);
    }

    void showAdmin() {
        PagedListPanel reports = new PagedListPanel(app, "Hàng đợi báo cáo", "ADMIN_REPORT_LIST", of("filter", ""), r -> {
            JPanel c = app.ui().card();
            c.add(app.ui().label("#" + id(r, "report") + " · " + str(r, "targetType") + " · " + str(r, "status"), false), BorderLayout.NORTH);
            c.add(app.ui().readable(str(r, "reason") + "\n" + str(r, "description")), BorderLayout.CENTER);
            c.add(app.ui().primary("Xem & xử lý", () -> reviewReport(id(r, "report"))), BorderLayout.SOUTH);
            return c;
        });
        PagedListPanel audit = new PagedListPanel(app, "Nhật ký quản trị", "ADMIN_AUDIT_LIST", of(), r -> {
            JPanel c = app.ui().card();
            c.add(app.ui().label("#" + id(r, "audit") + " · " + str(r, "action") + " · " + time(r), false), BorderLayout.NORTH);
            c.add(app.ui().readable(str(r, "reason", "summary")), BorderLayout.CENTER);
            c.add(app.ui().button("Chi tiết", () -> app.requests().query("ADMIN_AUDIT_GET", of("auditId", id(r, "audit")), data -> showRecord("Nhật ký quản trị", data))), BorderLayout.SOUTH);
            return c;
        });
        JPanel controls = app.ui().vertical();
        controls.setBorder(new EmptyBorder(25, 25, 25, 25));
        controls.add(app.ui().label("Khôi phục tài khoản / nhóm", true));
        JTextField user = new JTextField(), conversation = new JTextField(), newOwner = new JTextField(), version = new JTextField("1");
        JTextArea reason = app.ui().text("", 3);
        app.ui().addField(controls, "User ID cần mở khóa", user);
        app.ui().addField(controls, "Conversation ID", conversation);
        app.ui().addField(controls, "User ID chủ nhóm mới", newOwner);
        app.ui().addField(controls, "Phiên bản nhóm hiện tại", version);
        app.ui().addField(controls, "Lý do (bắt buộc)", app.ui().scroll(reason));
        controls.add(app.ui().horizontal(
                app.ui().button("Mở khóa tài khoản", () -> {
                    try {
                        app.requests().mutate("ADMIN_USER_UNSUSPEND", of("targetUserId", Long.parseLong(user.getText()), "reason", reason.getText()), null, r -> app.ui().info("Đã mở khóa tài khoản."));
                    } catch (NumberFormatException ex) { app.ui().info("Nhập ID hợp lệ."); }
                }),
                app.ui().button("Chuyển chủ nhóm", () -> {
                    try {
                        app.requests().mutate("ADMIN_GROUP_OWNER_TRANSFER", of("conversationId", Long.parseLong(conversation.getText()), "targetUserId", Long.parseLong(newOwner.getText()), "expectedVersion", Long.parseLong(version.getText()), "reason", reason.getText()), null, r -> app.ui().info("Đã chuyển quyền chủ nhóm."));
                    } catch (NumberFormatException ex) { app.ui().info("Nhập ID hợp lệ."); }
                }),
                app.ui().button("Đóng nhóm", () -> {
                    try {
                        if (app.ui().confirm("Đóng nhóm này bằng quyền quản trị?")) {
                            app.requests().mutate("ADMIN_GROUP_CLOSE", of("conversationId", Long.parseLong(conversation.getText()), "expectedVersion", Long.parseLong(version.getText()), "reason", reason.getText()), null, r -> app.ui().info("Đã đóng nhóm."));
                        }
                    } catch (NumberFormatException ex) { app.ui().info("Nhập ID hợp lệ."); }
                })
        ));
        JPanel panel = new JPanel(new BorderLayout());
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Báo cáo", reports.panel);
        tabs.addTab("Nhật ký", audit.panel);
        tabs.addTab("Khôi phục", app.ui().scroll(controls));
        panel.add(tabs);
        app.setView("admin", panel, this::showAdmin);
        reports.load(true);
        audit.load(true);
    }

    private void reviewReport(long reportId) {
        app.requests().query("ADMIN_REPORT_GET", of("reportId", reportId), data -> {
            Map<String, Object> report = map(data.get("report"));
            if (report.isEmpty()) report = data;
            Map<String, Object> r = report;
            JDialog d = app.ui().dialog("Báo cáo #" + reportId, 650, 620);
            JPanel p = app.ui().vertical();
            p.add(app.ui().label(str(r, "targetType") + " #" + num(r, "targetId") + " · " + str(r, "status"), true));
            p.add(app.ui().scroll(app.ui().readable(recordText(data))));
            JComboBox<String> action = new JComboBox<>(new String[]{"NO_ACTION", "HIDE_POST", "HIDE_COMMENT", "SUSPEND_USER"});
            JTextArea reason = app.ui().text("", 3);
            app.ui().addField(p, "Hành động xử lý", action);
            app.ui().addField(p, "Lý do quyết định", app.ui().scroll(reason));
            JButton claim = Theme.primaryButton("Nhận xử lý");
            JButton resolve = Theme.primaryButton("Xác nhận xử lý");
            claim.setEnabled("OPEN".equals(str(r, "status")));
            resolve.setEnabled("IN_REVIEW".equals(str(r, "status")) && num(r, "assignedAdminId") == id(app.session().currentUser(), "user"));
            claim.addActionListener(e -> app.requests().mutate("ADMIN_REPORT_CLAIM", of("reportId", reportId, "expectedVersion", num(r, "version")), claim, updated -> {
                d.dispose();
                reviewReport(reportId);
            }));
            resolve.addActionListener(e -> {
                if (reason.getText().isBlank()) { app.ui().info("Vui lòng nhập lý do quyết định."); return; }
                if (app.ui().confirm("Áp dụng quyết định quản trị và ghi nhật ký?")) {
                    app.requests().mutate("ADMIN_REPORT_RESOLVE", of("reportId", reportId, "action", action.getSelectedItem(), "reason", reason.getText(), "expectedVersion", num(r, "version")), resolve, updated -> {
                        d.dispose();
                        showAdmin();
                    });
                }
            });
            p.add(app.ui().horizontal(claim, resolve, app.ui().button("Đóng", d::dispose)));
            d.add(p);
            d.setVisible(true);
        });
    }

    private void showRecord(String title, Map<String, Object> record) {
        JDialog d = app.ui().dialog(title, 650, 500);
        d.add(app.ui().scroll(app.ui().readable(recordText(record))));
        d.setVisible(true);
    }

    private String recordText(Map<String, Object> data) {
        StringBuilder b = new StringBuilder();
        data.forEach((k, v) -> {
            if (!Set.of("udpKey", "password", "passwordHash").contains(k)) b.append(k).append(": ").append(v).append('\n');
        });
        return b.toString();
    }
}
