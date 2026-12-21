package com.p2p.server.repository;

import static com.p2p.server.database.SqlHelper.*;

import java.sql.*;
import java.util.*;

/** Uses the caller's transaction. This class never commits or closes the connection. */
public final class MessageRepository {
    private MessageRepository() {}

    public static Map<String, Object> getById(Connection c, long messageId) throws Exception {
        return one(
                c,
                "SELECT x.*,(SELECT media_id FROM media_bindings WHERE message_id=x.id) AS media_id FROM messages x WHERE x.id=?",
                messageId);
    }

    public static List<Map<String, Object>> findDirect(Connection c, long lowId, long highId)
            throws SQLException {
        return rows(
                c,
                "SELECT * FROM conversations WHERE kind='DIRECT' AND direct_low_id=? AND direct_high_id=?",
                lowId,
                highId);
    }

    public static long createDirect(
            Connection c, long lowId, long highId, long createdAt, long lastActivity)
            throws Exception {
        return insert(
                c,
                "INSERT INTO conversations(kind,direct_low_id,direct_high_id,created_at,last_activity_at) VALUES('DIRECT',?,?,?,?)",
                lowId,
                highId,
                createdAt,
                lastActivity);
    }

    public static List<Map<String, Object>> findByClientId(
            Connection c, long senderId, String clientMessageId) throws SQLException {
        return rows(
                c,
                "SELECT * FROM messages WHERE sender_id=? AND client_message_id=?",
                senderId,
                clientMessageId);
    }

    public static int advanceSequence(Connection c, long timestamp, long conversationId)
            throws SQLException {
        return update(
                c,
                "UPDATE conversations SET last_seq=last_seq+1,last_activity_at=? WHERE id=?",
                timestamp,
                conversationId);
    }

    public static Map<String, Object> currentSequence(Connection c, long conversationId)
            throws Exception {
        return one(c, "SELECT last_seq FROM conversations WHERE id=?", conversationId);
    }

    public static long create(
            Connection c,
            long conversationId,
            long sequence,
            long senderId,
            String clientMessageId,
            String fingerprint,
            String kind,
            String content,
            long createdAt)
            throws Exception {
        return insert(
                c,
                "INSERT INTO messages(conversation_id,conversation_seq,sender_id,client_message_id,payload_hash,kind,content,created_at) VALUES(?,?,?,?,?,?,?,?)",
                conversationId,
                sequence,
                senderId,
                clientMessageId,
                fingerprint,
                kind,
                content,
                createdAt);
    }

    public static Map<String, Object> lookupId(Connection c, long senderId, String clientMessageId)
            throws Exception {
        return one(
                c,
                "SELECT id FROM messages WHERE sender_id=? AND client_message_id=?",
                senderId,
                clientMessageId);
    }

    public static List<Map<String, Object>> history(
            Connection c,
            boolean after,
            long conversationId,
            long visibleFrom,
            long bound,
            int limit)
            throws SQLException {
        String history =
                """
                        SELECT x.*, profile.display_name AS sender_name, b.media_id,
                          (SELECT COUNT(*) FROM conversation_members r WHERE r.conversation_id=x.conversation_id
                            AND r.user_id<>x.sender_id AND r.left_at IS NULL AND r.visible_from_seq<=x.conversation_seq) AS recipient_count,
                          (SELECT SUM(CASE WHEN r.last_delivered_seq>=x.conversation_seq THEN 1 ELSE 0 END)
                            FROM conversation_members r WHERE r.conversation_id=x.conversation_id AND r.user_id<>x.sender_id
                            AND r.left_at IS NULL AND r.visible_from_seq<=x.conversation_seq) AS delivered_by_count,
                          (SELECT SUM(CASE WHEN r.last_read_seq>=x.conversation_seq THEN 1 ELSE 0 END)
                            FROM conversation_members r WHERE r.conversation_id=x.conversation_id AND r.user_id<>x.sender_id
                            AND r.left_at IS NULL AND r.visible_from_seq<=x.conversation_seq) AS read_by_count
                        FROM messages x JOIN profiles profile ON profile.user_id=x.sender_id
                        LEFT JOIN media_bindings b ON b.message_id=x.id
                        WHERE x.conversation_id=? AND x.conversation_seq>=? AND x.conversation_seq
                        """;
        return rows(
                c,
                history
                        + (after ? ">" : "<")
                        + "? ORDER BY x.conversation_seq "
                        + (after ? "ASC" : "DESC")
                        + " LIMIT ?",
                conversationId,
                visibleFrom,
                bound,
                limit);
    }

    public static List<Map<String, Object>> senderAt(
            Connection c, long conversationId, long sequence) throws SQLException {
        return rows(
                c,
                "SELECT sender_id FROM messages WHERE conversation_id=? AND conversation_seq=?",
                conversationId,
                sequence);
    }

    public static void recordReceipt(Connection c, boolean read, long seq, Object memberId)
            throws SQLException {
        String greatest =
                c.getMetaData().getDatabaseProductName().equals("MySQL") ? "GREATEST" : "max";
        update(
                c,
                "UPDATE conversation_members SET last_delivered_seq="
                        + greatest
                        + "(last_delivered_seq,?)"
                        + (read ? ",last_read_seq=" + greatest + "(last_read_seq,?)" : "")
                        + " WHERE id=?",
                read ? new Object[] {seq, seq, memberId} : new Object[] {seq, memberId});
    }

    public static final String CONVERSATIONS =
            "SELECT v.*,m.role,m.visible_from_seq,m.last_read_seq,m.last_delivered_seq,(SELECT count(*) FROM messages unread_message WHERE unread_message.conversation_id=v.id AND unread_message.sender_id<>m.user_id AND unread_message.conversation_seq>m.last_read_seq AND unread_message.conversation_seq>=m.visible_from_seq) AS unread,(SELECT latest.content FROM messages latest WHERE latest.conversation_id=v.id AND latest.conversation_seq>=m.visible_from_seq ORDER BY latest.conversation_seq DESC LIMIT 1) AS latest_preview FROM conversations v JOIN conversation_members m ON m.conversation_id=v.id WHERE m.user_id=? AND m.left_at IS NULL AND v.status='ACTIVE'";

    public static Map<String, Object> receiptCounts(
            Connection c, long sequence, long conversationId, long senderId) throws Exception {
        return one(
                c,
                "SELECT count(*) AS recipient_count,sum(CASE WHEN last_delivered_seq>=? THEN 1 ELSE 0 END) AS delivered_by_count,sum(CASE WHEN last_read_seq>=? THEN 1 ELSE 0 END) AS read_by_count FROM conversation_members WHERE conversation_id=? AND user_id<>? AND left_at IS NULL AND visible_from_seq<=?",
                sequence,
                sequence,
                conversationId,
                senderId,
                sequence);
    }

    public static List<Map<String, Object>> attachments(Connection c, Object messageId)
            throws SQLException {
        return rows(
                c,
                "SELECT m.id,m.original_name,m.mime_type,m.actual_size,m.sha256 FROM media m JOIN media_bindings b ON b.media_id=m.id WHERE b.message_id=?",
                messageId);
    }

    public static Map<String, Object> otherParticipant(
            Connection c, long conversationId, long userId) throws Exception {
        return one(
                c,
                "SELECT user_id FROM conversation_members WHERE conversation_id=? AND user_id<>?",
                conversationId,
                userId);
    }
}
