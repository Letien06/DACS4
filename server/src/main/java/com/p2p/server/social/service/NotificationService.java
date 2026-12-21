package com.p2p.server.social.service;

import static com.p2p.server.social.database.SqlHelper.*;
import static com.p2p.server.social.service.AccessPolicy.*;
import static com.p2p.server.social.service.RequestFields.*;

import com.p2p.server.social.SocialException;

import java.sql.*;
import java.util.*;

/** Notification queries and read markers. */
public final class NotificationService {
    private final ServiceContext ctx;
    private final PostService posts;

    public NotificationService(ServiceContext ctx, PostService posts) {
        this.ctx = ctx;
        this.posts = posts;
    }

    public Map<String, Object> listNotifications(
            Connection c, long actor, Map<String, Object> payload) throws Exception {
        return notifications(c, actor, payload);
    }

    public Map<String, Object> countUnread(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        return map(
                "unreadCount",
                lng(
                        one(
                                c,
                                "SELECT count(*) n FROM notifications WHERE recipient_id=? AND is_read=0",
                                actor),
                        "n"));
    }

    public Map<String, Object> markRead(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        Object raw = payload.get("notificationIds");
        if (!(raw instanceof List<?> list) || list.size() > 50) throw error("INVALID_REQUEST");
        for (Object id : list) {
            if (!(id instanceof Number n)) throw error("INVALID_REQUEST");
            update(
                    c,
                    "UPDATE notifications SET is_read=1 WHERE recipient_id=? AND id=?",
                    actor,
                    n.longValue());
        }
        return map(
                "unreadCount",
                lng(
                        one(
                                c,
                                "SELECT count(*) n FROM notifications WHERE recipient_id=? AND is_read=0",
                                actor),
                        "n"));
    }

    public Map<String, Object> readThrough(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long bound = ctx.anchor(actor, "NOTIFICATION_THROUGH", payload.get("throughCursor"));
        if (bound == Long.MAX_VALUE) throw error("INVALID_REQUEST");
        update(
                c,
                "UPDATE notifications SET is_read=1 WHERE recipient_id=? AND id<=?",
                actor,
                bound);
        return map("read", true);
    }

    public Map<String, Object> notifications(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        boolean unread = Boolean.TRUE.equals(payload.get("unreadOnly"));
        Map<String, Object> result =
                ctx.page(
                        c,
                        actor,
                        "NOTIFICATION_LIST" + unread,
                        payload,
                        "SELECT * FROM notifications WHERE recipient_id=? "
                                + (unread ? "AND is_read=0 " : "")
                                + "AND id<? ORDER BY id DESC",
                        List.of(actor));
        for (Object raw : (List<?>) result.get("items")) {
            Map<String, Object> n = (Map<String, Object>) raw;
            boolean available = true;
            try {
                if (n.get("postId") != null) {
                    if ("MODERATION".equals(n.get("type")))
                        posts.postDetails(c, actor, lng(n, "postId"));
                    else posts.post(c, actor, lng(n, "postId"));
                }
                if (n.get("commentId") != null) {
                    Map<String, Object> x =
                            one(
                                    c,
                                    "SELECT * FROM comments WHERE id=? AND status='ACTIVE'",
                                    n.get("commentId"));
                    posts.post(c, actor, lng(x, "postId"));
                    n.put("postId", x.get("postId"));
                    if (blocked(c, actor, lng(x, "authorId"))) throw error("NOT_FOUND");
                }
                if (n.get("conversationId") != null) member(c, actor, lng(n, "conversationId"));
                if (n.get("actorId") != null
                        && n.get("conversationId") == null
                        && (blocked(c, actor, lng(n, "actorId"))
                                || !"ACTIVE".equals(current(c, lng(n, "actorId")).get("status"))))
                    throw error("NOT_FOUND");
            } catch (SocialException e) {
                available = false;
            }
            n.put("available", available);
            if (n.get("reportId") != null) {
                Map<String, Object> report =
                        one(
                                c,
                                "SELECT resolution,description FROM reports WHERE id=?",
                                n.get("reportId"));
                n.put("resolution", report.get("resolution"));
                List<Map<String, Object>> reason =
                        rows(
                                c,
                                "SELECT reason FROM audit_logs WHERE report_id=? AND action<>'CLAIM_REPORT' AND action<>'VIEW_REPORT' ORDER BY id DESC LIMIT 1",
                                n.get("reportId"));
                if (!reason.isEmpty()) n.put("moderationReason", reason.get(0).get("reason"));
            }
            if (!available) {
                n.remove("actorId");
                n.remove("postId");
                n.remove("commentId");
                n.remove("relationId");
                n.remove("groupInviteId");
            }
        }
        long max =
                lng(
                        one(
                                c,
                                "SELECT coalesce(max(id),0) n FROM notifications WHERE recipient_id=?",
                                actor),
                        "n");
        result.put("throughCursor", ctx.cursor(actor, "NOTIFICATION_THROUGH", max));
        return result;
    }
}
