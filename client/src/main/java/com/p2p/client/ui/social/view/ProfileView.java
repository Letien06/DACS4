package com.p2p.client.ui.social.view;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.component.PagedListPanel;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.util.Map;
import javax.swing.JPanel;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.name;
import static com.p2p.client.ui.social.Values.of;
import static com.p2p.client.ui.social.Values.str;

/** Public user details and actions on another account. */
public final class ProfileView {
    private final SocialWindow app;

    public ProfileView(SocialWindow app) {
        this.app = app;
    }

    void showProfile(long uid) {
        PagedListPanel timeline = new PagedListPanel(app, "Bài viết của người dùng", "PROFILE_POSTS_GET", of("authorId", uid), app.posts()::postCard);
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(Theme.CHAT_BACKGROUND);
        JPanel profile = app.ui().vertical();
        profile.add(app.ui().label("Đang tải hồ sơ…", false));
        panel.add(profile, BorderLayout.NORTH);
        panel.add(timeline.panel, BorderLayout.CENTER);
        app.setView("profile", panel, () -> showProfile(uid));
        long token = app.generation();
        app.requests().query("PROFILE_GET", of("targetUserId", uid), r -> {
            if (token != app.generation()) return;
            Map<String, Object> u = map(r.get("profile"));
            if (u.isEmpty()) u = r;
            profile.removeAll();
            JPanel header = app.ui().card();
            String avatarMediaId = str(u, "avatarMediaId");
            header.add(app.ui().horizontal(app.ui().avatar(u, 64), app.ui().label(name(u), true), app.ui().label("@" + str(u, "username"), false)), BorderLayout.NORTH);
            header.add(app.ui().readable(str(u, "bio")), BorderLayout.CENTER);
            JPanel actions = app.ui().horizontal();
            if (!avatarMediaId.isBlank()) actions.add(app.ui().button("Xem avatar", () -> app.media().preview(app, avatarMediaId)));
            if (uid != id(app.session().currentUser(), "user")) {
                actions.add(app.ui().button("Kết bạn", () -> app.friends().sendFriendRequest(uid, app.people()::showPeople)));
                actions.add(app.ui().primary("Nhắn tin", () -> app.chatView().openDirect(uid)));
                actions.add(app.ui().button("Chặn", () -> app.people().block(uid, true)));
                actions.add(app.ui().button("Báo cáo", () -> app.admin().report("USER", uid)));
            } else {
                actions.add(app.ui().primary("Chỉnh sửa hồ sơ", app.settings()::showSettings));
            }
            header.add(actions, BorderLayout.SOUTH);
            profile.add(header);
            profile.revalidate();
            profile.repaint();
        });
        timeline.load(true);
    }
}
