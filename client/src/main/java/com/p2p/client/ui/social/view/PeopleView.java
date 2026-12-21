package com.p2p.client.ui.social.view;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.component.PagedListPanel;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.border.EmptyBorder;
import static com.p2p.client.ui.social.Values.bool;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.name;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.of;
import static com.p2p.client.ui.social.Values.rows;
import static com.p2p.client.ui.social.Values.str;

/** Friends, received and sent invitations, presence and user search. */
public final class PeopleView {
    private final SocialWindow app;

    public PeopleView(SocialWindow app) {
        this.app = app;
    }

    public void showPeople() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(Theme.CHAT_BACKGROUND);
        JTabbedPane tabs = new JTabbedPane();
        panel.add(app.ui().titled("Bạn bè & tìm kiếm người dùng", app.ui().button("Làm mới", this::showPeople)), BorderLayout.NORTH);
        panel.add(tabs, BorderLayout.CENTER);

        List<PagedListPanel> pages = new ArrayList<>();
        for (String kind : List.of("FRIENDS", "INCOMING", "OUTGOING")) {
            PagedListPanel page = new PagedListPanel(app, switch (kind) {
                case "FRIENDS" -> "Bạn bè";
                case "INCOMING" -> "Lời mời nhận được";
                default -> "Lời mời đã gửi";
            }, "RELATION_LIST", of("kind", kind), r -> relationCard(r, kind));
            if ("FRIENDS".equals(kind)) bindPresence(page);
            pages.add(page);
            tabs.addTab(switch (kind) {
                case "FRIENDS" -> "Bạn bè";
                case "INCOMING" -> "Đã nhận";
                default -> "Đã gửi";
            }, page.panel);
        }

        JTextField search = new JTextField(30);
        PagedListPanel results = new PagedListPanel(app, "Kết quả tìm kiếm", "USER_SEARCH", of("query", ""), this::userCard);
        results.status.setText("Nhập ít nhất 2 ký tự để tìm kiếm người dùng.");
        results.more.setEnabled(false);

        JPanel find = new JPanel(new BorderLayout(8, 8));
        find.setBackground(Theme.CHAT_BACKGROUND);
        find.setBorder(new EmptyBorder(12, 20, 8, 20));
        find.add(app.ui().horizontal(search, app.ui().primary("Tìm kiếm", () -> {
            if (search.getText().trim().length() < 2) {
                app.ui().info("Vui lòng nhập ít nhất 2 ký tự.");
                return;
            }
            results.setFilter("query", search.getText().trim());
            results.load(true);
        })), BorderLayout.NORTH);
        find.add(results.panel, BorderLayout.CENTER);
        tabs.addTab("Tìm người", find);

        app.setView("people", panel, this::showPeople);
        for (PagedListPanel page : pages) page.load(true);
    }

    static Map<String, Object> relationUser(Map<String, Object> r) {
        Map<String, Object> u = map(r.get("user"));
        if (u.isEmpty()) u = map(r.get("otherUser"));
        if (u.isEmpty()) u = map(r.get("targetUser"));
        if (u.isEmpty()) u = r;
        return u;
    }

    private JComponent relationCard(Map<String, Object> r, String kind) {
        JPanel c = app.ui().card();
        Map<String, Object> u = relationUser(r);
        long uid = num(u, "userId", "id", "otherUserId", "targetUserId");
        if (uid == 0) {
            long requester = num(r, "requesterId"), addressee = num(r, "addresseeId");
            uid = requester == id(app.session().currentUser(), "user") ? addressee : requester;
        }
        long target = uid;
        JLabel presence = app.ui().label("FRIENDS".equals(kind) ? "Đang cập nhật..." : "Lời mời kết bạn", false);
        presence.putClientProperty("presenceUserId", target);
        c.add(app.ui().horizontal(app.ui().avatar(u, 42), app.ui().button(name(u), () -> app.profile().showProfile(target)), presence), BorderLayout.NORTH);

        long relation = id(r, "relation");
        JPanel actions = app.ui().horizontal();
        if ("INCOMING".equals(kind)) {
            actions.add(app.ui().primary("Chấp nhận", () -> app.friends().accept(relation, num(r, "version"), this::showPeople)));
            actions.add(app.ui().button("Từ chối", () -> app.friends().reject(relation, num(r, "version"), this::showPeople)));
        } else if ("OUTGOING".equals(kind)) {
            actions.add(app.ui().button("Hủy lời mời", () -> app.friends().cancel(relation, num(r, "version"), this::showPeople)));
        } else {
            actions.add(app.ui().primary("Nhắn tin", () -> app.chatView().openDirect(target)));
            actions.add(app.ui().button("Hủy kết bạn", () -> {
                if (app.ui().confirm("Hủy kết bạn với người này?")) {
                    app.friends().remove(relation, this::showPeople);
                }
            }));
        }
        actions.add(app.ui().button("Chặn", () -> block(target, true)));
        c.add(actions, BorderLayout.SOUTH);
        return c;
    }

    void bindPresence(PagedListPanel page) {
        page.onPage(items -> {
            long generation = app.generation();
            List<Long> ids = items.stream()
                    .map(row -> num(relationUser(row), "userId", "otherUserId", "targetUserId"))
                    .filter(id -> id > 0).toList();
            app.requests().query("PRESENCE_GET", of("userIds", ids), presence -> {
                if (generation != app.generation()) return;
                for (Map<String, Object> state : rows(presence.get("items"))) {
                    updatePresence(page.list, num(state, "userId"), bool(state, "online"), num(state, "asOf"));
                }
            });
        });
    }

    public static void updatePresence(Container parent, long userId, boolean online, long asOf) {
        for (Component c : parent.getComponents()) {
            if (c instanceof JLabel lbl && Objects.equals(lbl.getClientProperty("presenceUserId"), userId)) {
                lbl.setText(online ? "● Đang online" : "○ Offline");
                lbl.setForeground(online ? Theme.ONLINE : Theme.MUTED);
            } else if (c instanceof Container child) {
                updatePresence(child, userId, online, asOf);
            }
        }
    }

    private JComponent userCard(Map<String, Object> user) {
        JPanel c = app.ui().card();
        long uid = id(user, "user");
        c.add(app.ui().horizontal(app.ui().avatar(user, 40), app.ui().button(name(user), () -> app.profile().showProfile(uid)), app.ui().label("@" + str(user, "username"), false)), BorderLayout.NORTH);
        c.add(app.ui().readable(str(user, "bio")), BorderLayout.CENTER);
        c.add(app.ui().horizontal(app.ui().button("Kết bạn",
                        () -> app.friends().sendFriendRequest(uid,
                        () -> app.ui().info("Đã gửi lời mời kết bạn!"))),
                app.ui().primary("Nhắn tin", () -> app.chatView().openDirect(uid))), BorderLayout.SOUTH);
        return c;
    }

    void block(long uid, boolean blocked) {
        if (blocked && !app.ui().confirm("Chặn người dùng này? Bạn sẽ không nhận tin nhắn trực tiếp từ họ.")) return;
        app.friends().setBlocked(uid, blocked, this::showPeople);
    }
}
