package com.p2p.client.ui.social.view;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.component.PagedListPanel;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.awt.Component;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import static com.p2p.client.ui.social.Values.bool;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.name;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.of;
import static com.p2p.client.ui.social.Values.rows;
import static com.p2p.client.ui.social.Values.str;
import static com.p2p.client.ui.social.Values.time;

/** Post details, comments and post cards. */
public final class PostView {
    private final SocialWindow app;

    public PostView(SocialWindow app) {
        this.app = app;
    }

    void showPost(long postId) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(Theme.CHAT_BACKGROUND);
        JPanel top = app.ui().vertical();
        top.add(app.ui().label("Đang tải bài viết…", false));
        panel.add(top, BorderLayout.NORTH);

        long[] postOwner = {0};
        PagedListPanel comments = new PagedListPanel(app, "Bình luận", "COMMENT_LIST", of("postId", postId), comment -> {
            JPanel c = app.ui().card();
            c.add(app.ui().label(str(comment, "authorName", "displayName") + " · " + time(comment), false), BorderLayout.NORTH);
            c.add(app.ui().readable(bool(comment, "tombstone") ? "Nội dung không khả dụng" : str(comment, "content")), BorderLayout.CENTER);
            if (bool(comment, "tombstone")) return c;
            JPanel actions = app.ui().horizontal(app.ui().button("Báo cáo", () -> app.admin().report("COMMENT", id(comment, "comment"))));
            if (num(comment, "authorId") == id(app.session().currentUser(), "user") || postOwner[0] == id(app.session().currentUser(), "user")) {
                actions.add(app.ui().button("Xóa", () -> {
                    if (app.ui().confirm("Xóa bình luận này?")) {
                        app.requests().mutate("COMMENT_DELETE", of("commentId", id(comment, "comment")), null, r -> showPost(postId));
                    }
                }));
            }
            c.add(actions, BorderLayout.SOUTH);
            return c;
        });

        panel.add(comments.panel, BorderLayout.CENTER);
        JTextArea input = app.ui().text("", 2);
        JButton send = Theme.primaryButton("Bình luận");
        send.addActionListener(e -> {
            if (!input.getText().isBlank()) {
                app.requests().mutate("COMMENT_CREATE", of("postId", postId, "content", input.getText()), send, r -> {
                    input.setText("");
                    showPost(postId);
                });
            }
        });
        panel.add(app.ui().horizontal(app.ui().scroll(input), send), BorderLayout.SOUTH);
        app.setView("post", panel, () -> showPost(postId));
        long token = app.generation();
        app.requests().query("POST_GET", of("postId", postId), r -> {
            if (token != app.generation()) return;
            Map<String, Object> post = map(r.get("post"));
            if (post.isEmpty()) post = r;
            postOwner[0] = num(post, "authorId");
            top.removeAll();
            top.add(postCard(post));
            top.revalidate();
            top.repaint();
            if (bool(post, "unavailable") || "HIDDEN".equals(str(post, "status"))) {
                input.setEnabled(false);
                send.setEnabled(false);
                panel.remove(comments.panel);
                panel.add(app.ui().label("Bình luận và tương tác không khả dụng.", false));
                panel.revalidate();
            } else comments.load(true);
        });
    }

    public JComponent postCard(Map<String, Object> post) {
        JPanel c = app.ui().card();
        long postId = id(post, "post");
        c.putClientProperty("postId", postId);
        Map<String, Object> author = map(post.get("author"));
        if (author.isEmpty()) author = of("userId", num(post, "authorId"), "displayName", str(post, "authorName", "displayName"), "avatarMediaId", str(post, "authorAvatarMediaId"));
        Map<String, Object> profile = author;
        c.add(app.ui().horizontal(app.ui().avatar(author, 40), app.ui().button(name(author), () -> app.profile().showProfile(id(profile, "user"))), app.ui().label(time(post), false)), BorderLayout.NORTH);
        if (bool(post, "unavailable") || "HIDDEN".equals(str(post, "status"))) {
            c.add(app.ui().readable("Bài viết đã bị ẩn.\n" + str(post, "moderationReason")), BorderLayout.CENTER);
            return c;
        }
        JPanel content = app.ui().vertical();
        content.add(app.ui().readable(str(post, "content")));
        List<Map<String, Object>> images = rows(post.get("media"));
        if (images.isEmpty()) images = rows(post.get("images"));
        List<Component> imageButtons = new ArrayList<>();
        for (Map<String, Object> image : images) {
            String mid = str(image, "mediaId", "id");
            imageButtons.add(app.ui().photo(mid, str(image, "fileName")));
        }
        if (imageButtons.isEmpty() && post.get("mediaIds") instanceof Collection<?> ids) {
            for (Object raw : ids) {
                String mid = String.valueOf(raw);
                imageButtons.add(app.ui().photo(mid, ""));
            }
        }
        if (!imageButtons.isEmpty()) content.add(app.ui().horizontal(imageButtons.toArray(Component[]::new)));
        c.add(content, BorderLayout.CENTER);

        JButton like = app.ui().button((bool(post, "liked") ? "♥ Đã thích" : "♡ Thích") + " (" + num(post, "likeCount") + ")", () -> {});
        like.addActionListener(e -> app.requests().mutate("LIKE_SET", of("postId", postId, "liked", !bool(post, "liked")), like, r -> app.refreshCurrent()));
        JPanel actions = app.ui().horizontal(like, app.ui().button("Bình luận (" + num(post, "commentCount") + ")", () -> showPost(postId)), app.ui().button("Báo cáo", () -> app.admin().report("POST", postId)));
        if (num(post, "authorId") == id(app.session().currentUser(), "user") || id(author, "user") == id(app.session().currentUser(), "user")) {
            actions.add(app.ui().button("Xóa", () -> {
                if (app.ui().confirm("Xóa bài viết này?")) {
                    app.requests().mutate("POST_DELETE", of("postId", postId, "expectedVersion", num(post, "version")), null, r -> app.refreshCurrent());
                }
            }));
        }
        c.add(actions, BorderLayout.SOUTH);
        return c;
    }
}
