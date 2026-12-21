package com.p2p.server.repository;

import static com.p2p.server.database.SqlHelper.*;

import com.p2p.server.exception.SocialException;

import java.sql.*;
import java.util.*;

/** Uses the caller's transaction. This class never commits or closes the connection. */
public final class FriendRepository {
    private FriendRepository() {}

    public static List<Map<String, Object>> findActive(Connection c, long lowId, long highId)
            throws SQLException {
        return rows(
                c,
                "SELECT * FROM relationships WHERE low_user_id=? AND high_user_id=? AND status IN('PENDING','ACCEPTED')",
                lowId,
                highId);
    }

    public static long createPending(
            Connection c, long requesterId, long addresseeId, long createdAt) throws Exception {
        return insert(
                c,
                "INSERT INTO relationships(low_user_id,high_user_id,requester_id,addressee_id,status,requested_at) VALUES(?,?,?,?,'PENDING',?)",
                Math.min(requesterId, addresseeId),
                Math.max(requesterId, addresseeId),
                requesterId,
                addresseeId,
                createdAt);
    }

    public static Map<String, Object> getById(Connection c, long id) throws Exception {
        return one(c, "SELECT * FROM relationships WHERE id=?", id);
    }

    public static int resolve(Connection c, String status, long timestamp, long id)
            throws SQLException {
        return update(
                c,
                "UPDATE relationships SET status=?,version=version+1,resolved_at=? WHERE id=?",
                status,
                timestamp,
                id);
    }

    public static String relationsSql(String kind) throws SocialException {
        String predicate =
                switch (kind) {
                    case "INCOMING" -> "addressee_id=? AND status='PENDING'";
                    case "OUTGOING" -> "requester_id=? AND status='PENDING'";
                    case "FRIENDS" -> "(low_user_id=? OR high_user_id=?) AND status='ACCEPTED'";
                    default -> throw new SocialException("INVALID_REQUEST", "INVALID REQUEST");
                };
        return "SELECT * FROM relationships WHERE " + predicate + " AND id<? ORDER BY id DESC";
    }

    public static List<Map<String, Object>> findBlock(Connection c, long blockerId, long blockedId)
            throws SQLException {
        return rows(
                c,
                "SELECT 1 FROM blocks WHERE blocker_id=? AND blocked_id=?",
                blockerId,
                blockedId);
    }

    public static int block(Connection c, long blockerId, long blockedId, long createdAt)
            throws SQLException {
        return update(c, "INSERT INTO blocks VALUES(?,?,?)", blockerId, blockedId, createdAt);
    }

    public static int revokeBetween(Connection c, long timestamp, long lowId, long highId)
            throws SQLException {
        return update(
                c,
                "UPDATE relationships SET status=CASE status WHEN 'PENDING' THEN 'CANCELLED' ELSE 'REMOVED' END,version=version+1,resolved_at=? WHERE low_user_id=? AND high_user_id=? AND status IN('PENDING','ACCEPTED')",
                timestamp,
                lowId,
                highId);
    }

    public static int unblock(Connection c, long blockerId, long blockedId) throws SQLException {
        return update(
                c, "DELETE FROM blocks WHERE blocker_id=? AND blocked_id=?", blockerId, blockedId);
    }

    public static final String BLOCKED_USERS =
            "SELECT u.id,u.username,p.display_name FROM blocks b JOIN users u ON u.id=b.blocked_id JOIN profiles p ON p.user_id=u.id WHERE b.blocker_id=? AND u.id<? ORDER BY u.id DESC";

    public static int bumpVersions(Connection c, long firstId, long secondId) throws SQLException {
        return update(
                c,
                "UPDATE users SET relationships_version=relationships_version+1 WHERE id IN(?,?)",
                firstId,
                secondId);
    }

    public static List<Map<String, Object>> blocksBetween(Connection c, long firstId, long secondId)
            throws SQLException {
        return rows(
                c,
                "SELECT 1 FROM blocks WHERE (blocker_id=? AND blocked_id=?) OR(blocker_id=? AND blocked_id=?)",
                firstId,
                secondId,
                secondId,
                firstId);
    }

    public static List<Map<String, Object>> accepted(Connection c, long lowId, long highId)
            throws SQLException {
        return rows(
                c,
                "SELECT 1 FROM relationships WHERE low_user_id=? AND high_user_id=? AND status='ACCEPTED'",
                lowId,
                highId);
    }
}
