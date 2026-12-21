package com.p2p.server.repository;

import static com.p2p.server.database.SqlHelper.*;

import java.sql.*;
import java.util.*;

/** Uses the caller's transaction. This class never commits or closes the connection. */
public final class GroupRepository {
    private GroupRepository() {}

    public static long create(
            Connection c, String title, long ownerId, long createdAt, long lastActivity)
            throws Exception {
        return insert(
                c,
                "INSERT INTO conversations(kind,title,owner_id,created_at,last_activity_at) VALUES('GROUP',?,?,?,?)",
                title,
                ownerId,
                createdAt,
                lastActivity);
    }

    public static List<Map<String, Object>> findMember(Connection c, long groupId, long userId)
            throws SQLException {
        return rows(
                c,
                "SELECT 1 FROM conversation_members WHERE conversation_id=? AND user_id=? AND left_at IS NULL",
                groupId,
                userId);
    }

    public static int expireInvites(Connection c, long groupId, long timestamp)
            throws SQLException {
        return update(
                c,
                "UPDATE group_invites SET status='EXPIRED' WHERE conversation_id=? AND expires_at<? AND status='PENDING'",
                groupId,
                timestamp);
    }

    public static List<Map<String, Object>> findInvite(Connection c, long groupId, long userId)
            throws SQLException {
        return rows(
                c,
                "SELECT * FROM group_invites WHERE conversation_id=? AND invitee_id=? AND status='PENDING'",
                groupId,
                userId);
    }

    public static Map<String, Object> memberCount(Connection c, long groupId) throws Exception {
        return one(
                c,
                "SELECT count(*) n FROM conversation_members WHERE conversation_id=? AND left_at IS NULL",
                groupId);
    }

    public static Map<String, Object> pendingCount(Connection c, long groupId) throws Exception {
        return one(
                c,
                "SELECT count(*) n FROM group_invites WHERE conversation_id=? AND status='PENDING'",
                groupId);
    }

    public static long invite(
            Connection c,
            long groupId,
            long inviterId,
            long inviteeId,
            long expiresAt,
            long createdAt)
            throws Exception {
        return insert(
                c,
                "INSERT INTO group_invites(conversation_id,inviter_id,invitee_id,status,expires_at,created_at) VALUES(?,?,?,'PENDING',?,?)",
                groupId,
                inviterId,
                inviteeId,
                expiresAt,
                createdAt);
    }

    public static int expireForUser(Connection c, long timestamp, long userId) throws SQLException {
        return update(
                c,
                "UPDATE group_invites SET status='EXPIRED' WHERE status='PENDING' AND expires_at<=? AND(invitee_id=? OR conversation_id IN(SELECT id FROM conversations WHERE owner_id=?))",
                timestamp,
                userId,
                userId);
    }

    public static final String INVITES =
            "SELECT i.*,v.title FROM group_invites i JOIN conversations v ON v.id=i.conversation_id WHERE(i.invitee_id=? OR v.owner_id=?) AND i.id<? ORDER BY i.id DESC";

    public static Map<String, Object> getInvite(Connection c, long inviteId) throws Exception {
        return one(c, "SELECT * FROM group_invites WHERE id=?", inviteId);
    }

    public static Map<String, Object> getActive(Connection c, long groupId) throws Exception {
        return one(c, "SELECT * FROM conversations WHERE id=? AND status='ACTIVE'", groupId);
    }

    public static int bumpVersion(Connection c, long groupId) throws SQLException {
        return update(c, "UPDATE conversations SET version=version+1 WHERE id=?", groupId);
    }

    public static int resolveInvite(Connection c, String status, long inviteId)
            throws SQLException {
        return update(c, "UPDATE group_invites SET status=? WHERE id=?", status, inviteId);
    }

    public static final String MEMBERS =
            "SELECT m.id,m.user_id,m.role,p.display_name FROM conversation_members m JOIN profiles p ON p.user_id=m.user_id WHERE m.conversation_id=? AND m.left_at IS NULL AND m.id<? ORDER BY m.id DESC";

    public static Map<String, Object> getById(Connection c, long groupId) throws Exception {
        return one(
                c,
                "SELECT * FROM conversations WHERE id=? AND kind='GROUP' AND status='ACTIVE'",
                groupId);
    }

    public static int rename(Connection c, String title, long groupId) throws SQLException {
        return update(c, "UPDATE conversations SET title=? WHERE id=?", title, groupId);
    }

    public static int endMembership(Connection c, long timestamp, long groupId, long userId)
            throws SQLException {
        return update(
                c,
                "UPDATE conversation_members SET left_at=? WHERE conversation_id=? AND user_id=? AND left_at IS NULL",
                timestamp,
                groupId,
                userId);
    }

    public static int close(Connection c, long groupId) throws SQLException {
        return update(c, "UPDATE conversations SET status='CLOSED' WHERE id=?", groupId);
    }

    public static int endMemberships(Connection c, long timestamp, long groupId)
            throws SQLException {
        return update(
                c,
                "UPDATE conversation_members SET left_at=? WHERE conversation_id=? AND left_at IS NULL",
                timestamp,
                groupId);
    }

    public static int cancelInvites(Connection c, long groupId) throws SQLException {
        return update(
                c,
                "UPDATE group_invites SET status='CANCELLED' WHERE conversation_id=? AND status='PENDING'",
                groupId);
    }

    public static int demote(Connection c, long groupId, long userId) throws SQLException {
        return update(
                c,
                "UPDATE conversation_members SET role='MEMBER' WHERE conversation_id=? AND user_id=? AND left_at IS NULL",
                groupId,
                userId);
    }

    public static int promote(Connection c, long groupId, long userId) throws SQLException {
        return update(
                c,
                "UPDATE conversation_members SET role='OWNER' WHERE conversation_id=? AND user_id=? AND left_at IS NULL",
                groupId,
                userId);
    }

    public static int setOwner(Connection c, long ownerId, long groupId) throws SQLException {
        return update(c, "UPDATE conversations SET owner_id=? WHERE id=?", ownerId, groupId);
    }

    public static Map<String, Object> membership(Connection c, long userId, long conversationId)
            throws Exception {
        return one(
                c,
                "SELECT m.*,v.kind,v.status,v.last_seq,v.version,v.owner_id FROM conversation_members m JOIN conversations v ON v.id=m.conversation_id WHERE m.user_id=? AND m.conversation_id=? AND m.left_at IS NULL AND v.status='ACTIVE'",
                userId,
                conversationId);
    }

    public static Map<String, Object> activeCount(Connection c, long conversationId)
            throws Exception {
        return one(
                c,
                "SELECT count(*) n FROM conversation_members m JOIN users u ON u.id=m.user_id WHERE m.conversation_id=? AND m.left_at IS NULL AND u.status='ACTIVE'",
                conversationId);
    }

    public static List<Map<String, Object>> recipients(Connection c, long conversationId)
            throws SQLException {
        return rows(
                c,
                "SELECT user_id FROM conversation_members WHERE conversation_id=? AND left_at IS NULL",
                conversationId);
    }

    public static int joinConversation(
            Connection c,
            long conversationId,
            long userId,
            String role,
            long joinedAt,
            long visibleFrom,
            long delivered,
            long readThrough)
            throws SQLException {
        return update(
                c,
                "INSERT INTO conversation_members(conversation_id,user_id,role,joined_at,visible_from_seq,last_delivered_seq,last_read_seq) VALUES(?,?,?,?,?,?,?)",
                conversationId,
                userId,
                role,
                joinedAt,
                visibleFrom,
                delivered,
                readThrough);
    }
}
