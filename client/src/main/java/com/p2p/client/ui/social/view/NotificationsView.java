package com.p2p.client.ui.social.view;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.component.PagedListPanel;
import java.awt.BorderLayout;
import java.util.List;
import java.util.Map;
import javax.swing.JPanel;
import static com.p2p.client.ui.social.Values.bool;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.of;
import static com.p2p.client.ui.social.Values.str;
import static com.p2p.client.ui.social.Values.time;

/** Notification list and navigation to the associated conversation, profile or post. */
public final class NotificationsView {
    private final SocialWindow app;

    public NotificationsView(SocialWindow app) {
        this.app = app;
    }

    void showNotifications() {
        PagedListPanel page = new PagedListPanel(app, "Thông báo", "NOTIFICATION_LIST", of("unreadOnly", false), n -> {
            JPanel c = app.ui().card();
            long nid = id(n, "notification");
            boolean available = !Boolean.FALSE.equals(n.get("available"));
            boolean read = bool(n, "read") || bool(n, "isRead") || num(n, "isRead") > 0;
            c.add(app.ui().label((read ? "" : "● ") + notificationTitle(str(n, "kind", "title", "type")) + " · " + time(n), false), BorderLayout.NORTH);
            c.add(app.ui().readable(available ? str(n, "content", "body", "preview") : "Nội dung không còn khả dụng."), BorderLayout.CENTER);
            JPanel actions = app.ui().horizontal(app.ui().button("Đánh dấu đã đọc", () -> app.requests().mutate("NOTIFICATION_READ", of("notificationIds", List.of(nid)), null, r -> {
                app.events().refreshCount();
                showNotifications();
            })));
            if (available) {
                actions.add(app.ui().primary("Mở nội dung", () -> {
                    app.requests().mutate("NOTIFICATION_READ", of("notificationIds", List.of(nid)), null, r -> app.events().refreshCount());
                    Map<String, Object> target = map(n.get("target"));
                    String type = str(n, "targetType");
                    if (type.isBlank()) type = str(target, "type", "targetType");
                    long id = num(n, "targetId");
                    if (id == 0) id = num(target, "id", "targetId");
                    switch (type) {
                        case "POST", "COMMENT" -> app.posts().showPost(num(n, "postId") > 0 ? num(n, "postId") : id);
                        case "USER", "PROFILE" -> app.profile().showProfile(id);
                        case "CONVERSATION", "MESSAGE", "GROUP" -> {
                            long cid = num(n, "conversationId");
                            if (cid == 0) cid = id;
                            app.chatView().openChat(of("conversationId", cid, "title", "Cuộc trò chuyện #" + cid));
                        }
                        case "RELATION", "FRIEND_REQUEST" -> app.people().showPeople();
                        default -> app.conversations().showConversations();
                    }
                }));
            }
            c.add(actions, BorderLayout.SOUTH);
            return c;
        });
        app.setView("notifications", page.panel, this::showNotifications);
        page.load(true);
        app.events().refreshCount();
    }

    private String notificationTitle(String type) {
        return switch (type) {
            case "FRIEND_REQUEST" -> "Lời mời kết bạn";
            case "FRIEND_ACCEPT" -> "Lời mời kết bạn được chấp nhận";
            case "LIKE" -> "Có người thích bài viết";
            case "COMMENT" -> "Bình luận mới";
            case "MESSAGE" -> "Tin nhắn mới";
            case "GROUP_INVITE" -> "Lời mời vào nhóm";
            default -> type;
        };
    }
}
