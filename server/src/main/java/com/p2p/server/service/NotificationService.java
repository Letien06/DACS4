package com.p2p.server.service;

import static com.p2p.server.database.SqlHelper.*;
import static com.p2p.server.service.AccessPolicy.*;
import static com.p2p.server.service.RequestFields.*;

import com.p2p.server.exception.SocialException;
import com.p2p.server.repository.NotificationRepository;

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
        return map("unreadCount", lng(NotificationRepository.unreadCount(c, actor), "n"));
    }

    public Map<String, Object> markRead(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        Object raw = payload.get("notificationIds");
        if (!(raw instanceof List<?> list) || list.size() > 50) throw error("INVALID_REQUEST");
        for (Object id : list) {
            if (!(id instanceof Number n)) throw error("INVALID_REQUEST");
            NotificationRepository.markRead(c, actor, n.longValue());
        }
        return map("unreadCount", lng(NotificationRepository.unreadCount(c, actor), "n"));
    }

    public Map<String, Object> readThrough(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long bound = ctx.anchor(actor, "NOTIFICATION_THROUGH", payload.get("throughCursor"));
        if (bound == Long.MAX_VALUE) throw error("INVALID_REQUEST");
        NotificationRepository.readThrough(c, actor, bound);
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
                        NotificationRepository.notificationsSql(unread),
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
                    Map<String, Object> x = NotificationRepository.comment(c, n.get("commentId"));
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
                Map<String, Object> report = NotificationRepository.report(c, n.get("reportId"));
                n.put("resolution", report.get("resolution"));
                List<Map<String, Object>> reason =
                        NotificationRepository.auditReason(c, n.get("reportId"));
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
        long max = lng(NotificationRepository.latestId(c, actor), "n");
        result.put("throughCursor", ctx.cursor(actor, "NOTIFICATION_THROUGH", max));
        return result;
    }
}
