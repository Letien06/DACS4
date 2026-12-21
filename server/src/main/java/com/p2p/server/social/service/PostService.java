package com.p2p.server.social.service;

import static com.p2p.server.social.database.SqlHelper.*;
import static com.p2p.server.social.service.AccessPolicy.*;
import static com.p2p.server.social.service.RequestFields.*;

import com.p2p.server.social.SocialException;

import java.sql.*;
import java.util.*;

/** Posts, feed visibility, comments and likes. */
public final class PostService {
    private final ServiceContext ctx;

    public PostService(ServiceContext ctx) {
        this.ctx = ctx;
    }

    String postPolicy(long actor) {
        return "p.status='ACTIVE' AND u.status='ACTIVE' AND NOT EXISTS(SELECT 1 FROM blocks b WHERE(b.blocker_id="
                + actor
                + " AND b.blocked_id=p.author_id) OR(b.blocked_id="
                + actor
                + " AND b.blocker_id=p.author_id)) AND(p.author_id="
                + actor
                + " OR p.visibility='PUBLIC' OR(p.visibility='FRIENDS' AND EXISTS(SELECT 1 FROM relationships r WHERE r.status='ACCEPTED' AND ((r.low_user_id="
                + actor
                + " AND r.high_user_id=p.author_id) OR (r.high_user_id="
                + actor
                + " AND r.low_user_id=p.author_id)))))";
    }

    public Map<String, Object> post(Connection c, long actor, long id) throws Exception {
        Map<String, Object> payload =
                one(
                        c,
                        "SELECT p.* FROM posts p JOIN users u ON u.id=p.author_id WHERE p.id=? AND "
                                + postPolicy(actor),
                        id);
        payload.put("postId", id);
        Map<String, Object> author = current(c, lng(payload, "authorId"));
        payload.put("authorName", author.get("displayName"));
        payload.put("authorUsername", author.get("username"));
        payload.put("authorAvatarMediaId", author.get("avatarMediaId"));
        payload.put(
                "media",
                rows(
                        c,
                        "SELECT m.id AS media_id,m.original_name AS file_name,m.mime_type,m.actual_size AS size,m.sha256,b.slot FROM media m JOIN media_bindings b ON b.media_id=m.id WHERE b.post_id=? ORDER BY b.slot",
                        id));
        payload.put(
                "mediaIds",
                rows(c, "SELECT media_id FROM media_bindings WHERE post_id=? ORDER BY slot", id)
                        .stream()
                        .map(m -> m.get("mediaId"))
                        .toList());
        payload.put(
                "likeCount",
                lng(
                        one(
                                c,
                                "SELECT count(*) AS n FROM post_likes l JOIN users u ON u.id=l.user_id WHERE l.post_id=? AND u.status='ACTIVE' AND NOT EXISTS(SELECT 1 FROM blocks b WHERE(b.blocker_id=? AND b.blocked_id=l.user_id) OR(b.blocked_id=? AND b.blocker_id=l.user_id))",
                                id,
                                actor,
                                actor),
                        "n"));
        payload.put(
                "liked",
                !rows(c, "SELECT 1 FROM post_likes WHERE post_id=? AND user_id=?", id, actor)
                        .isEmpty());
        payload.put(
                "commentCount",
                lng(
                        one(
                                c,
                                "SELECT count(*) AS n FROM comments x JOIN users u ON u.id=x.author_id WHERE x.post_id=? AND x.status='ACTIVE' AND u.status='ACTIVE' AND NOT EXISTS(SELECT 1 FROM blocks b WHERE(b.blocker_id=? AND b.blocked_id=x.author_id) OR(b.blocked_id=? AND b.blocker_id=x.author_id))",
                                id,
                                actor,
                                actor),
                        "n"));
        return payload;
    }

    public Map<String, Object> createPost(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        String content = payload.containsKey("content") ? text(payload, "content", 5000, true) : "";
        String visibility = visibility(payload);
        List<String> media = mediaIds(payload);
        if (content.isEmpty() && media.isEmpty()) throw error("INVALID_REQUEST");
        long id =
                insert(
                        c,
                        "INSERT INTO posts(author_id,content,visibility,created_at,updated_at) VALUES(?,?,?,?,?)",
                        actor,
                        content,
                        visibility,
                        now(),
                        now());
        for (int i = 0; i < media.size(); i++)
            ctx.attach(c, actor, media.get(i), "POST_IMAGE", "post_id", id, i);
        ctx.event(c, "POST_INVALIDATED", "POST", id, 1, publicAudience(c));
        return map("postId", id, "version", 1);
    }

    public Map<String, Object> getPost(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        return postDetails(c, actor, number(payload, "postId"));
    }

    public Map<String, Object> changePost(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "postId");
        Map<String, Object> r = post(c, actor, id);
        if (lng(r, "authorId") != actor) throw error("ACTION_FORBIDDEN");
        version(r, payload);
        if (operation.equals("POST_DELETE"))
            update(
                    c,
                    "UPDATE posts SET status='DELETED',version=version+1,deleted_at=?,updated_at=? WHERE id=?",
                    now(),
                    now(),
                    id);
        else {
            String content = text(payload, "content", 5000, true);
            if (content.isEmpty()
                    && rows(c, "SELECT 1 FROM media_bindings WHERE post_id=?", id).isEmpty())
                throw error("INVALID_REQUEST");
            update(
                    c,
                    "UPDATE posts SET content=?,visibility=?,version=version+1,updated_at=? WHERE id=?",
                    content,
                    visibility(payload),
                    now(),
                    id);
        }
        ctx.event(c, "POST_INVALIDATED", "POST", id, lng(r, "version") + 1, publicAudience(c));
        return map("postId", id, "version", lng(r, "version") + 1);
    }

    public Map<String, Object> listPosts(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        long author = operation.equals("PROFILE_POSTS_GET") ? number(payload, "authorId") : 0;
        String scope = operation + author;
        String visible =
                author == actor
                        ? "("
                                + postPolicy(actor)
                                + " OR (p.author_id="
                                + actor
                                + " AND p.status='HIDDEN'))"
                        : postPolicy(actor);
        if (author != 0) visible += " AND p.author_id=" + author;
        String select =
                """
                        SELECT /*+ JOIN_ORDER(p,u,profile) */ p.*, p.id AS post_id, u.username AS author_username, profile.display_name AS author_name,
                        (SELECT media_id FROM media_bindings WHERE avatar_user_id=p.author_id) AS author_avatar_media_id,
                        (SELECT COUNT(*) FROM post_likes WHERE post_id=p.id AND user_id=?) AS liked,
                        (SELECT COUNT(*) FROM post_likes l JOIN users liker ON liker.id=l.user_id
                            WHERE l.post_id=p.id AND liker.status='ACTIVE' AND NOT EXISTS
                            (SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=l.user_id)
                              OR (b.blocked_id=? AND b.blocker_id=l.user_id))) AS like_count,
                        (SELECT COUNT(*) FROM comments x JOIN users commenter ON commenter.id=x.author_id
                            WHERE x.post_id=p.id AND x.status='ACTIVE' AND commenter.status='ACTIVE' AND NOT EXISTS
                            (SELECT 1 FROM blocks b WHERE (b.blocker_id=? AND b.blocked_id=x.author_id)
                              OR (b.blocked_id=? AND b.blocker_id=x.author_id))) AS comment_count
                        FROM posts p JOIN users u ON u.id=p.author_id JOIN profiles profile ON profile.user_id=u.id WHERE
                        """;
        if (author == 0 && c.getMetaData().getDatabaseProductName().equals("MySQL")) {
            // Read only the newest matching posts before evaluating the per-post counts.
            select =
                    select.replace(
                            "FROM posts p JOIN", "FROM posts p FORCE INDEX (ix_posts_feed) JOIN");
        }
        Map<String, Object> result =
                ctx.orderedPage(
                        c,
                        actor,
                        scope,
                        payload,
                        select + visible,
                        "p.created_at",
                        "createdAt",
                        "p.id",
                        List.of(actor, actor, actor, actor, actor));
        List<Map<String, Object>> items = (List<Map<String, Object>>) result.get("items");
        Map<Long, List<Map<String, Object>>> attachments = new HashMap<>();
        for (var item : items) attachments.put(lng(item, "id"), new ArrayList<>());
        if (!items.isEmpty()) {
            String marks = String.join(",", Collections.nCopies(items.size(), "?"));
            var files =
                    rows(
                            c,
                            "SELECT b.post_id,m.id AS media_id,m.original_name AS file_name,m.mime_type,"
                                    + "m.actual_size AS size,m.sha256,b.slot FROM media_bindings b JOIN media m ON m.id=b.media_id "
                                    + "WHERE b.post_id IN ("
                                    + marks
                                    + ") ORDER BY b.slot",
                            attachments.keySet().toArray());
            for (var file : files) attachments.get(file.remove("postId")).add(file);
        }
        for (int index = 0; index < items.size(); index++) {
            var item = items.get(index);
            long id = lng(item, "id");
            if ("HIDDEN".equals(item.get("status"))) {
                items.set(index, postDetails(c, actor, id));
                continue;
            }
            item.put("liked", lng(item, "liked") > 0);
            item.put("media", attachments.get(id));
            item.put("mediaIds", attachments.get(id).stream().map(m -> m.get("mediaId")).toList());
        }
        return result;
    }

    public Map<String, Object> createComment(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "postId");
        Map<String, Object> post = post(c, actor, id);
        long comment =
                insert(
                        c,
                        "INSERT INTO comments(post_id,author_id,content,created_at) VALUES(?,?,?,?)",
                        id,
                        actor,
                        text(payload, "content", 1000, false),
                        now());
        ctx.notifyUser(
                c,
                lng(post, "authorId"),
                actor,
                "COMMENT",
                "comment:" + comment,
                "comment_id",
                comment,
                0);
        ctx.event(c, "COMMENT_INVALIDATED", "POST", id, lng(post, "version"), publicAudience(c));
        return map("commentId", comment);
    }

    public Map<String, Object> deleteComment(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "commentId");
        Map<String, Object> comment = one(c, "SELECT * FROM comments WHERE id=?", id),
                post = post(c, actor, lng(comment, "postId"));
        if (actor != lng(comment, "authorId") && actor != lng(post, "authorId"))
            throw error("ACTION_FORBIDDEN");
        update(c, "UPDATE comments SET status='DELETED',deleted_at=? WHERE id=?", now(), id);
        ctx.event(
                c,
                "COMMENT_INVALIDATED",
                "POST",
                lng(comment, "postId"),
                lng(post, "version"),
                publicAudience(c));
        return map("commentId", id, "status", "DELETED");
    }

    public Map<String, Object> listComments(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "postId");
        post(c, actor, id);
        Map<String, Object> result = ascendingComments(c, actor, id, payload);
        for (Object obj : (List<?>) result.get("items")) {
            Map<String, Object> x = (Map<String, Object>) obj;
            if (!"ACTIVE".equals(x.get("status"))
                    || blocked(c, actor, lng(x, "authorId"))
                    || !"ACTIVE".equals(current(c, lng(x, "authorId")).get("status"))) {
                x.remove("content");
                x.remove("authorId");
                x.put("tombstone", true);
            } else {
                x.put("authorName", current(c, lng(x, "authorId")).get("displayName"));
            }
        }
        return result;
    }

    public Map<String, Object> setLike(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "postId");
        Map<String, Object> r = post(c, actor, id);
        boolean liked = bool(payload, "liked");
        if (liked) {
            if (rows(c, "SELECT 1 FROM post_likes WHERE post_id=? AND user_id=?", id, actor)
                    .isEmpty()) update(c, "INSERT INTO post_likes VALUES(?,?,?)", id, actor, now());
            ctx.notifyUser(
                    c,
                    lng(r, "authorId"),
                    actor,
                    "LIKE",
                    "like:" + id + ":" + actor + ":" + (now() / 86400000),
                    "post_id",
                    id,
                    0);
        } else update(c, "DELETE FROM post_likes WHERE post_id=? AND user_id=?", id, actor);
        Map<String, Object> updated = post(c, actor, id);
        ctx.event(c, "LIKE_INVALIDATED", "POST", id, lng(updated, "version"), publicAudience(c));
        return map("liked", liked, "count", updated.get("likeCount"));
    }

    String visibility(Map<String, Object> payload) throws Exception {
        String v =
                payload.containsKey("visibility")
                        ? text(payload, "visibility", 20, false)
                        : "FRIENDS";
        if (!Set.of("PUBLIC", "FRIENDS", "ONLY_ME").contains(v)) throw error("INVALID_REQUEST");
        return v;
    }

    List<String> mediaIds(Map<String, Object> payload) throws Exception {
        Object raw = payload.getOrDefault("mediaIds", List.of());
        if (!(raw instanceof List<?> list) || list.size() > 4) throw error("INVALID_REQUEST");
        List<String> result = new ArrayList<>();
        for (Object o : list)
            if (o instanceof String s && s.length() < 100 && !result.contains(s)) result.add(s);
            else throw error("INVALID_REQUEST");
        return result;
    }

    Map<String, Object> ascendingComments(
            Connection c, long actor, long post, Map<String, Object> payload) throws Exception {
        String scope = "COMMENT_LIST" + post;
        long after =
                payload.get("cursor") == null ? 0 : ctx.anchor(actor, scope, payload.get("cursor"));
        int count = ctx.limit(payload, 50);
        List<Map<String, Object>> items =
                rows(
                        c,
                        "SELECT * FROM comments WHERE post_id=? AND id>? ORDER BY created_at ASC,id ASC LIMIT ?",
                        post,
                        after,
                        count + 1);
        boolean more = items.size() > count;
        if (more) items.remove(items.size() - 1);
        return map(
                "items",
                items,
                "nextCursor",
                more ? ctx.cursor(actor, scope, lng(items.get(items.size() - 1), "id")) : null,
                "hasMore",
                more);
    }

    Map<String, Object> postDetails(Connection c, long actor, long id) throws Exception {
        try {
            return post(c, actor, id);
        } catch (SocialException e) {
            if (!e.code().equals("NOT_FOUND")) throw e;
        }
        Map<String, Object> metadata =
                one(
                        c,
                        "SELECT id,id AS post_id,author_id,visibility,status,version,created_at,updated_at FROM posts WHERE id=? AND author_id=? AND status='HIDDEN'",
                        id,
                        actor);
        List<Map<String, Object>> audit =
                rows(
                        c,
                        "SELECT reason FROM audit_logs WHERE action='HIDE_POST' AND target_type='POST' AND target_id=? ORDER BY id DESC LIMIT 1",
                        id);
        metadata.put("unavailable", true);
        metadata.put("authorName", current(c, actor).get("displayName"));
        if (!audit.isEmpty()) metadata.put("moderationReason", audit.get(0).get("reason"));
        return metadata;
    }
}
