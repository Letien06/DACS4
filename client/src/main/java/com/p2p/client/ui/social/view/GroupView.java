package com.p2p.client.ui.social.view;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.component.PagedListPanel;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongConsumer;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import static com.p2p.client.ui.social.Values.bool;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.name;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.of;
import static com.p2p.client.ui.social.Values.rows;
import static com.p2p.client.ui.social.Values.str;

/** Group creation, membership, roles and invitations. */
public final class GroupView {
    private final SocialWindow app;

    public GroupView(SocialWindow app) {
        this.app = app;
    }

    void createGroup() {
        String title = JOptionPane.showInputDialog(app, "Nhập tên nhóm trò chuyện mới:", "Tạo nhóm SafeChat", JOptionPane.QUESTION_MESSAGE);
        if (title == null || title.isBlank()) return;
        app.requests().mutate("GROUP_CREATE", of("title", title.trim()), null, r -> {
            Map<String, Object> c = map(r.get("conversation"));
            if (c.isEmpty()) c = new LinkedHashMap<>(r);
            c.putIfAbsent("kind", "GROUP");
            c.putIfAbsent("ownerId", id(app.session().currentUser(), "user"));
            app.chatView().openChat(c);
        });
    }

    void groupInfo(Map<String, Object> original) {
        long cid = id(original, "conversation");
        if (!"GROUP".equals(str(original, "type", "kind"))) {
            app.ui().info("Đây là cuộc trò chuyện cá nhân.");
            return;
        }
        boolean owner = num(original, "ownerId") == id(app.session().currentUser(), "user") || "OWNER".equals(str(original, "role"));
        JDialog d = app.ui().dialog("Thông tin nhóm · " + name(original), 680, 560);
        JPanel p = new JPanel(new BorderLayout(10, 10));
        p.setBackground(Theme.SURFACE);

        JPanel header = app.ui().vertical();
        header.setOpaque(false);
        header.add(app.ui().label(name(original), true));
        header.add(app.ui().readable("Thành viên nhóm có thể xem lịch sử từ thời điểm tham gia."));

        JTextField titleField = new JTextField(name(original));
        if (owner) {
            JButton renameBtn = Theme.primaryButton("Đổi tên nhóm");
            renameBtn.addActionListener(e -> app.requests().mutate("GROUP_RENAME", of("conversationId", cid, "title", titleField.getText().trim(), "expectedVersion", num(original, "version")), null, r -> {
                d.dispose();
                app.conversations().showConversations();
            }));
            header.add(app.ui().horizontal(titleField, renameBtn));
        }

        JPanel groupActions = app.ui().horizontal();
        if (owner) {
            groupActions.add(app.ui().button("Mời bạn bè", () -> selectFriend(uid -> app.requests().mutate("GROUP_INVITE", of("conversationId", cid, "targetUserId", uid), null, r -> app.ui().info("Đã gửi lời mời vào nhóm!")))));
        }
        groupActions.add(app.ui().button("Rời nhóm", () -> {
            if (app.ui().confirm(owner ? "Chủ nhóm cần chuyển quyền trước khi rời (trừ khi là thành viên duy nhất). Bạn muốn tiếp tục?" : "Rời khỏi nhóm này? Bạn sẽ không thể xem lịch sử sau này.")) {
                app.requests().mutate("GROUP_LEAVE", of("conversationId", cid, "expectedVersion", num(original, "version")), null, r -> {
                    d.dispose();
                    app.conversations().showConversations();
                });
            }
        }));
        if (owner) {
            groupActions.add(app.ui().button("Giải tán nhóm", () -> {
                if (app.ui().confirm("Giải tán nhóm này cho tất cả thành viên?")) {
                    app.requests().mutate("GROUP_DISBAND", of("conversationId", cid, "expectedVersion", num(original, "version")), null, r -> {
                        d.dispose();
                        app.conversations().showConversations();
                    });
                }
            }));
        }
        header.add(groupActions);
        p.add(header, BorderLayout.NORTH);

        JPanel members = app.ui().vertical();
        p.add(app.ui().scroll(members), BorderLayout.CENTER);
        JLabel status = app.ui().label("Đang tải danh sách thành viên…", false);
        String[] cursor = {null};
        JButton more = Theme.ghostButton("Tải thêm");

        Runnable load = () -> {
            Map<String, Object> request = of("conversationId", cid, "limit", 20, "cursor", cursor[0]);
            app.requests().query("GROUP_MEMBERS_GET", request, r -> {
                if (members.getComponentCount() >= 60) members.removeAll();
                for (Map<String, Object> member : rows(r.get("items"))) {
                    Map<String, Object> user = map(member.get("user"));
                    if (user.isEmpty()) user = member;
                    long uid = id(user, "user");
                    JPanel row = app.ui().card();
                    row.add(app.ui().label(name(user) + " · " + str(member, "role"), false), BorderLayout.WEST);
                    JPanel actions = app.ui().horizontal();
                    if (owner && uid != id(app.session().currentUser(), "user")) {
                        actions.add(app.ui().button("Chuyển quyền chủ", () -> {
                            if (app.ui().confirm("Chuyển quyền chủ nhóm cho người này?")) {
                                app.requests().mutate("GROUP_OWNER_TRANSFER", of("conversationId", cid, "userId", uid, "expectedVersion", num(original, "version")), null, x -> {
                                    d.dispose();
                                    app.conversations().showConversations();
                                });
                            }
                        }));
                        actions.add(app.ui().button("Mời ra khỏi nhóm", () -> {
                            if (app.ui().confirm("Mời thành viên này ra khỏi nhóm?")) {
                                app.requests().mutate("GROUP_KICK", of("conversationId", cid, "userId", uid, "expectedVersion", num(original, "version")), null, x -> {
                                    d.dispose();
                                    app.conversations().showConversations();
                                });
                            }
                        }));
                    }
                    row.add(actions, BorderLayout.EAST);
                    members.add(row);
                    members.add(Box.createVerticalStrut(6));
                }
                cursor[0] = str(r, "nextCursor");
                more.setEnabled(bool(r, "hasMore") || !cursor[0].isBlank());
                status.setText("Chỉ chủ nhóm có quyền đổi tên và quản lý thành viên.");
                members.revalidate();
                members.repaint();
            });
        };
        more.addActionListener(e -> load.run());
        p.add(app.ui().horizontal(status, more), BorderLayout.SOUTH);
        d.add(p);
        d.setVisible(true);
        load.run();
    }

    private void selectFriend(LongConsumer selection) {
        JDialog d = app.ui().dialog("Chọn bạn bè", 520, 480);
        PagedListPanel page = new PagedListPanel(app, "Mời bạn bè vào nhóm", "RELATION_LIST", of("kind", "FRIENDS"), rel -> {
            Map<String, Object> u = PeopleView.relationUser(rel);
            long uid = id(u, "user");
            JPanel row = app.ui().card();
            row.add(app.ui().button(name(u), () -> {
                d.dispose();
                selection.accept(uid);
            }), BorderLayout.CENTER);
            return row;
        });
        app.people().bindPresence(page);
        d.add(page.panel);
        d.setVisible(true);
        page.load(true);
    }
}
