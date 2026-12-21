package com.p2p.server.social.service;

import static com.p2p.server.social.database.SqlHelper.*;
import static com.p2p.server.social.service.AccessPolicy.*;
import static com.p2p.server.social.service.RequestFields.*;

import java.sql.*;
import java.util.*;

/** Report handling, moderation decisions and their audit trail. */
public final class AdminService {
    private final ServiceContext ctx;
    private final GroupService groups;
    private final PostService posts;

    public AdminService(ServiceContext ctx, GroupService groups, PostService posts) {
        this.ctx = ctx;
        this.groups = groups;
        this.posts = posts;
    }

    public void admin(Connection c, long actor) throws Exception {
        if (!"ADMIN".equals(current(c, actor).get("role"))) throw error("ACTION_FORBIDDEN");
    }

    void audit(
            Connection c,
            long admin,
            Long report,
            String action,
            String target,
            long id,
            String reason,
            Object before,
            Object after)
            throws Exception {
        update(
                c,
                "INSERT INTO audit_logs(admin_id,report_id,action,target_type,target_id,reason,before_json,after_json,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
                admin,
                report,
                action,
                target,
                id,
                reason,
                ctx.json.writeValueAsString(before),
                ctx.json.writeValueAsString(after),
                now());
    }

    public Map<String, Object> report(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        String target = text(payload, "targetType", 20, false);
        long id = number(payload, "targetId");
        Map<String, Object> snapshot;
        switch (target) {
            case "USER" -> {
                snapshot = current(c, id);
                if (!"ACTIVE".equals(snapshot.get("status")) || blocked(c, actor, id))
                    throw error("NOT_FOUND");
                snapshot =
                        map(
                                "id",
                                id,
                                "username",
                                snapshot.get("username"),
                                "displayName",
                                snapshot.get("displayName"),
                                "bio",
                                snapshot.get("bio"));
            }
            case "POST" -> snapshot = posts.post(c, actor, id);
            case "COMMENT" -> {
                snapshot = one(c, "SELECT * FROM comments WHERE id=? AND status='ACTIVE'", id);
                posts.post(c, actor, lng(snapshot, "postId"));
                if (blocked(c, actor, lng(snapshot, "authorId"))) throw error("NOT_FOUND");
            }
            default -> throw error("INVALID_REQUEST");
        }
        String reason = text(payload, "reason", 60, false);
        if (!Set.of("SPAM", "HARASSMENT", "HATE_SPEECH", "INAPPROPRIATE", "IMPERSONATION", "OTHER")
                .contains(reason)) throw error("INVALID_REQUEST");
        List<Map<String, Object>> old =
                rows(
                        c,
                        "SELECT id FROM reports WHERE reporter_id=? AND target_type=? AND target_id=? AND status IN('OPEN','IN_REVIEW')",
                        actor,
                        target,
                        id);
        if (!old.isEmpty()) return map("reportId", old.get(0).get("id"));
        long report =
                insert(
                        c,
                        "INSERT INTO reports(reporter_id,target_type,target_id,reason,description,snapshot_json,created_at) VALUES(?,?,?,?,?,?,?)",
                        actor,
                        target,
                        id,
                        reason,
                        payload.containsKey("description")
                                ? text(payload, "description", 1000, true)
                                : "",
                        ctx.json.writeValueAsString(snapshot),
                        now());
        return map("reportId", report);
    }

    public Map<String, Object> listReports(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        String filter = payload.containsKey("filter") ? text(payload, "filter", 30, true) : "";
        if (!filter.isEmpty()
                && !Set.of("OPEN", "IN_REVIEW", "RESOLVED", "DISMISSED").contains(filter))
            throw error("INVALID_REQUEST");
        return ctx.page(
                c,
                actor,
                operation + filter,
                payload,
                "SELECT id,reporter_id,target_type,target_id,reason,status,version,assigned_admin_id,created_at FROM reports WHERE "
                        + (filter.isEmpty() ? "1=1" : "status='" + filter + "'")
                        + " AND id<? ORDER BY id DESC",
                List.of());
    }

    public Map<String, Object> getReport(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "reportId");
        Map<String, Object> r = one(c, "SELECT * FROM reports WHERE id=?", id);
        audit(c, actor, id, "VIEW_REPORT", "REPORT", id, "Report review", Map.of(), Map.of());
        return r;
    }

    public Map<String, Object> claimReport(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "reportId");
        Map<String, Object> r = one(c, "SELECT * FROM reports WHERE id=?", id);
        version(r, payload);
        if (!"OPEN".equals(r.get("status"))) throw error("INVALID_STATE");
        update(
                c,
                "UPDATE reports SET status='IN_REVIEW',assigned_admin_id=?,version=version+1 WHERE id=?",
                actor,
                id);
        audit(
                c,
                actor,
                id,
                "CLAIM_REPORT",
                "REPORT",
                id,
                "Claim",
                map("status", "OPEN"),
                map("status", "IN_REVIEW"));
        return map("reportId", id, "status", "IN_REVIEW", "version", lng(r, "version") + 1);
    }

    public Map<String, Object> resolveReport(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "reportId");
        Map<String, Object> r = one(c, "SELECT * FROM reports WHERE id=?", id);
        version(r, payload);
        if (!"IN_REVIEW".equals(r.get("status")) || lng(r, "assignedAdminId") != actor)
            throw error("INVALID_STATE");
        String action = text(payload, "action", 40, false),
                reason = text(payload, "reason", 1000, false),
                target = (String) r.get("targetType");
        long targetId = lng(r, "targetId");
        String targetTable =
                target.equals("USER") ? "users" : target.equals("POST") ? "posts" : "comments";
        Map<String, Object> beforeState =
                one(c, "SELECT id,status FROM " + targetTable + " WHERE id=?", targetId);
        switch (action) {
            case "HIDE_POST" -> {
                if (!target.equals("POST")) throw error("INVALID_REQUEST");
                update(
                        c,
                        "UPDATE posts SET status='HIDDEN',version=version+1,updated_at=? WHERE id=?",
                        now(),
                        targetId);
                ctx.event(
                        c,
                        "POST_INVALIDATED",
                        "POST",
                        targetId,
                        0,
                        List.of(
                                lng(
                                        one(c, "SELECT author_id FROM posts WHERE id=?", targetId),
                                        "authorId")));
            }
            case "HIDE_COMMENT" -> {
                if (!target.equals("COMMENT")) throw error("INVALID_REQUEST");
                update(c, "UPDATE comments SET status='HIDDEN' WHERE id=?", targetId);
            }
            case "SUSPEND_USER" -> {
                if (!target.equals("USER")) throw error("INVALID_REQUEST");
                Map<String, Object> u = current(c, targetId);
                if ("ADMIN".equals(u.get("role"))
                        && lng(
                                        one(
                                                c,
                                                "SELECT count(*) n FROM users WHERE role='ADMIN' AND status='ACTIVE'"),
                                        "n")
                                <= 1) throw error("ACTION_FORBIDDEN");
                update(
                        c,
                        "UPDATE users SET status='SUSPENDED',auth_version=auth_version+1 WHERE id=?",
                        targetId);
                ctx.event(
                        c,
                        "SESSION_REVOKED",
                        "USER",
                        targetId,
                        lng(u, "authVersion") + 1,
                        List.of(targetId));
            }
            case "NO_ACTION" -> {}
            default -> throw error("INVALID_REQUEST");
        }
        String status = action.equals("NO_ACTION") ? "DISMISSED" : "RESOLVED";
        update(
                c,
                "UPDATE reports SET status=?,resolution=?,version=version+1,resolved_at=? WHERE id=?",
                status,
                action,
                now(),
                id);
        audit(
                c,
                actor,
                id,
                action,
                target,
                targetId,
                reason,
                map("reportStatus", r.get("status"), "target", beforeState),
                map(
                        "reportStatus",
                        status,
                        "action",
                        action,
                        "target",
                        one(c, "SELECT id,status FROM " + targetTable + " WHERE id=?", targetId)));
        ctx.notifyUser(
                c,
                lng(r, "reporterId"),
                actor,
                "REPORT_RESOLVED",
                "report:" + id,
                "report_id",
                id,
                0);
        if (!action.equals("NO_ACTION")) {
            long affected =
                    target.equals("USER")
                            ? targetId
                            : lng(
                                    one(
                                            c,
                                            "SELECT author_id FROM "
                                                    + (target.equals("POST") ? "posts" : "comments")
                                                    + " WHERE id=?",
                                            targetId),
                                    "authorId");
            ctx.notifyUser(
                    c,
                    affected,
                    actor,
                    "MODERATION",
                    "moderation:" + id,
                    target.equals("POST")
                            ? "post_id"
                            : target.equals("COMMENT") ? "comment_id" : "target_user_id",
                    targetId,
                    0);
            update(
                    c,
                    "UPDATE notifications SET report_id=? WHERE recipient_id=? AND source_key=?",
                    id,
                    affected,
                    "moderation:" + id);
        }
        return map("reportId", id, "status", status, "version", lng(r, "version") + 1);
    }

    public Map<String, Object> unsuspendUser(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "targetUserId");
        Map<String, Object> before = current(c, id);
        String reason = text(payload, "reason", 1000, false);
        update(c, "UPDATE users SET status='ACTIVE',auth_version=auth_version+1 WHERE id=?", id);
        audit(
                c,
                actor,
                null,
                "UNSUSPEND_USER",
                "USER",
                id,
                reason,
                map("status", before.get("status")),
                map("status", "ACTIVE"));
        ctx.notifyUser(
                c,
                id,
                actor,
                "MODERATION",
                "unsuspend:" + id + ":" + now(),
                "target_user_id",
                id,
                0);
        return map("targetUserId", id, "status", "ACTIVE");
    }

    public Map<String, Object> manageGroup(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "conversationId");
        Map<String, Object> v =
                one(
                        c,
                        "SELECT * FROM conversations WHERE id=? AND kind='GROUP' AND status='ACTIVE'",
                        id);
        version(v, payload);
        long old = lng(v, "ownerId");
        if (!"SUSPENDED".equals(current(c, old).get("status"))) throw error("INVALID_STATE");
        List<Long> recipients = recipients(c, id);
        if (operation.equals("ADMIN_GROUP_CLOSE")) groups.closeGroup(c, id);
        else groups.transferOwner(c, id, old, number(payload, "targetUserId"));
        update(c, "UPDATE conversations SET version=version+1 WHERE id=?", id);
        audit(
                c,
                actor,
                null,
                operation,
                "CONVERSATION",
                id,
                text(payload, "reason", 1000, false),
                map("ownerId", old, "status", v.get("status")),
                map("status", operation.equals("ADMIN_GROUP_CLOSE") ? "CLOSED" : "ACTIVE"));
        ctx.event(
                c,
                "CONVERSATION_INVALIDATED",
                "CONVERSATION",
                id,
                lng(v, "version") + 1,
                recipients);
        return map("conversationId", id, "version", lng(v, "version") + 1);
    }

    public Map<String, Object> listAudit(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        String filter = payload.containsKey("filter") ? text(payload, "filter", 60, true) : "";
        if (!filter.isEmpty() && !filter.matches("[A-Z_]{1,60}")) throw error("INVALID_REQUEST");
        return ctx.page(
                c,
                actor,
                operation + filter,
                payload,
                "SELECT * FROM audit_logs WHERE "
                        + (filter.isEmpty() ? "1=1" : "action=?")
                        + " AND id<? ORDER BY id DESC",
                filter.isEmpty() ? List.of() : List.of(filter));
    }

    public Map<String, Object> getAudit(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        return one(c, "SELECT * FROM audit_logs WHERE id=?", number(payload, "auditId"));
    }
}
