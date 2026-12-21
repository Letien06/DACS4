package com.p2p.server.repository;

import static com.p2p.server.database.SqlHelper.*;

import java.sql.*;
import java.util.*;

/** Uses the caller's transaction. This class never commits or closes the connection. */
public final class NotificationRepository {
    private NotificationRepository() {}

    public static Map<String, Object> unreadCount(Connection c, long recipientId) throws Exception {
        return one(
                c,
                "SELECT count(*) n FROM notifications WHERE recipient_id=? AND is_read=0",
                recipientId);
    }

    public static int markRead(Connection c, long recipientId, long notificationId)
            throws SQLException {
        return update(
                c,
                "UPDATE notifications SET is_read=1 WHERE recipient_id=? AND id=?",
                recipientId,
                notificationId);
    }

    public static int readThrough(Connection c, long recipientId, long bound) throws SQLException {
        return update(
                c,
                "UPDATE notifications SET is_read=1 WHERE recipient_id=? AND id<=?",
                recipientId,
                bound);
    }

    public static String notificationsSql(boolean unread) {
        return "SELECT * FROM notifications WHERE recipient_id=? "
                + (unread ? "AND is_read=0 " : "")
                + "AND id<? ORDER BY id DESC";
    }

    public static Map<String, Object> comment(Connection c, Object commentId) throws Exception {
        return one(c, "SELECT * FROM comments WHERE id=? AND status='ACTIVE'", commentId);
    }

    public static Map<String, Object> report(Connection c, Object reportId) throws Exception {
        return one(c, "SELECT resolution,description FROM reports WHERE id=?", reportId);
    }

    public static List<Map<String, Object>> auditReason(Connection c, Object reportId)
            throws SQLException {
        return rows(
                c,
                "SELECT reason FROM audit_logs WHERE report_id=? AND action<>'CLAIM_REPORT' AND action<>'VIEW_REPORT' ORDER BY id DESC LIMIT 1",
                reportId);
    }

    public static Map<String, Object> latestId(Connection c, long recipientId) throws Exception {
        return one(
                c,
                "SELECT coalesce(max(id),0) n FROM notifications WHERE recipient_id=?",
                recipientId);
    }

    public static void upsert(
            Connection c,
            long recipient,
            long actor,
            String type,
            String key,
            String column,
            long id,
            long seq,
            long created,
            long updated)
            throws SQLException {
        if (!Set.of(
                        "conversation_id",
                        "post_id",
                        "comment_id",
                        "relation_id",
                        "group_invite_id",
                        "report_id",
                        "target_user_id")
                .contains(column))
            throw new IllegalArgumentException("Unknown notification reference");
        String conflict =
                c.getMetaData().getDatabaseProductName().equals("MySQL")
                        ? " AS incoming ON DUPLICATE KEY UPDATE latest_seq=incoming.latest_seq, updated_at=incoming.updated_at,"
                                + " is_read=CASE WHEN incoming.type='MESSAGE' THEN 0 ELSE notifications.is_read END"
                        : " ON CONFLICT(recipient_id,source_key) DO UPDATE SET latest_seq=excluded.latest_seq,"
                                + " updated_at=excluded.updated_at,is_read=CASE WHEN excluded.type='MESSAGE' THEN 0 ELSE notifications.is_read END";
        update(
                c,
                "INSERT INTO notifications(recipient_id,actor_id,type,source_key,"
                        + column
                        + ",latest_seq,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)"
                        + conflict,
                recipient,
                actor,
                type,
                key,
                id,
                seq,
                created,
                updated);
    }
}
