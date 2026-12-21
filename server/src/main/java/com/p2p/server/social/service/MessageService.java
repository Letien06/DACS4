package com.p2p.server.social.service;

import static com.p2p.server.social.database.SqlHelper.*;
import static com.p2p.server.social.service.AccessPolicy.*;
import static com.p2p.server.social.service.RequestFields.*;

import com.p2p.server.social.ImageModerationService;
import com.p2p.server.social.SocialException;

import java.sql.*;
import java.util.*;

/** Direct conversations, message history, delivery and read receipts. */
public final class MessageService {
    private final ServiceContext ctx;

    public MessageService(ServiceContext ctx) {
        this.ctx = ctx;
    }

    public Map<String, Object> message(Connection c, long actor, long id) throws Exception {
        Map<String, Object> r =
                one(
                        c,
                        "SELECT x.*,(SELECT media_id FROM media_bindings WHERE message_id=x.id) AS media_id FROM messages x WHERE x.id=?",
                        id);
        Map<String, Object> m = member(c, actor, lng(r, "conversationId"));
        if (lng(r, "conversationSeq") < lng(m, "visibleFromSeq")) throw error("NOT_FOUND");
        r.put("messageId", id);
        r.put("status", "STORED");
        receipts(c, r);
        return r;
    }

    public Map<String, Object> openDirect(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long b = number(payload, "targetUserId");
        friendship(c, actor, b);
        List<Map<String, Object>> existing =
                rows(
                        c,
                        "SELECT * FROM conversations WHERE kind='DIRECT' AND direct_low_id=? AND direct_high_id=?",
                        Math.min(actor, b),
                        Math.max(actor, b));
        long id;
        if (existing.isEmpty()) {
            id =
                    insert(
                            c,
                            "INSERT INTO conversations(kind,direct_low_id,direct_high_id,created_at,last_activity_at) VALUES('DIRECT',?,?,?,?)",
                            Math.min(actor, b),
                            Math.max(actor, b),
                            now(),
                            now());
            join(c, id, actor, "MEMBER", 1);
            join(c, id, b, "MEMBER", 1);
        } else id = lng(existing.get(0), "id");
        return map("conversationId", id);
    }

    public Map<String, Object> listConversations(
            Connection c, long actor, Map<String, Object> payload) throws Exception {
        return conversations(c, actor, payload);
    }

    public Map<String, Object> sendMessage(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long conversationId = number(payload, "conversationId");
        String clientMessageId = text(payload, "clientMessageId", 100, false);
        try {
            UUID.fromString(clientMessageId);
        } catch (Exception e) {
            throw error("INVALID_REQUEST");
        }
        String content = payload.containsKey("content") ? text(payload, "content", 4000, true) : "";
        String mediaId =
                payload.get("mediaId") == null ? null : text(payload, "mediaId", 100, false);
        if (content.isEmpty() && mediaId == null) throw error("INVALID_REQUEST");
        String fingerprint =
                ctx.hash(
                        map(
                                "conversationId",
                                conversationId,
                                "content",
                                content,
                                "mediaId",
                                mediaId));
        List<Map<String, Object>> old =
                rows(
                        c,
                        "SELECT * FROM messages WHERE sender_id=? AND client_message_id=?",
                        actor,
                        clientMessageId);
        if (!old.isEmpty()) {
            if (!fingerprint.equals(old.get(0).get("payloadHash")))
                throw error("IDEMPOTENCY_CONFLICT");
            Map<String, Object> r = old.get(0);
            return map(
                    "messageId",
                    r.get("id"),
                    "conversationSeq",
                    r.get("conversationSeq"),
                    "status",
                    "STORED");
        }
        sendPolicy(c, actor, conversationId);
        update(
                c,
                "UPDATE conversations SET last_seq=last_seq+1,last_activity_at=? WHERE id=?",
                now(),
                conversationId);
        long sequence =
                lng(
                        one(c, "SELECT last_seq FROM conversations WHERE id=?", conversationId),
                        "lastSeq");
        long messageId =
                insert(
                        c,
                        "INSERT INTO messages(conversation_id,conversation_seq,sender_id,client_message_id,payload_hash,kind,content,created_at) VALUES(?,?,?,?,?,?,?,?)",
                        conversationId,
                        sequence,
                        actor,
                        clientMessageId,
                        fingerprint,
                        mediaId == null ? "TEXT" : "FILE",
                        content,
                        now());
        if (mediaId != null) ctx.attach(c, actor, mediaId, "CHAT_FILE", "message_id", messageId, 0);
        List<Long> audience = recipients(c, conversationId);
        for (long recipient : audience)
            ctx.notifyUser(
                    c,
                    recipient,
                    actor,
                    "MESSAGE",
                    "message:" + conversationId,
                    "conversation_id",
                    conversationId,
                    sequence);
        ctx.event(c, "MESSAGE_CREATED", "MESSAGE", messageId, sequence, audience);
        return map("messageId", messageId, "conversationSeq", sequence, "status", "STORED");
    }

    public Map<String, Object> lookupMessage(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        String client = text(payload, "clientMessageId", 100, false);
        Map<String, Object> r =
                one(
                        c,
                        "SELECT id FROM messages WHERE sender_id=? AND client_message_id=?",
                        actor,
                        client);
        return message(c, actor, lng(r, "id"));
    }

    public Map<String, Object> getHistory(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "conversationId");
        Map<String, Object> m = member(c, actor, id);
        if (payload.containsKey("afterSeq") && payload.containsKey("beforeSeq"))
            throw error("INVALID_REQUEST");
        int limit = ctx.limit(payload, 100);
        boolean after = payload.containsKey("afterSeq");
        long bound =
                after
                        ? number(payload, "afterSeq")
                        : payload.containsKey("beforeSeq")
                                ? number(payload, "beforeSeq")
                                : Long.MAX_VALUE;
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
        var list =
                rows(
                        c,
                        history
                                + (after ? ">" : "<")
                                + "? ORDER BY x.conversation_seq "
                                + (after ? "ASC" : "DESC")
                                + " LIMIT ?",
                        id,
                        lng(m, "visibleFromSeq"),
                        bound,
                        limit + 1);
        boolean more = list.size() > limit;
        if (more) list.remove(list.size() - 1);
        for (var item : list) {
            if (item.get("mediaId") != null) addAttachment(c, item);
            setReceiptStatus(item);
        }
        return map(
                "items",
                list,
                "hasMore",
                more,
                "latestSeq",
                m.get("lastSeq"),
                "visibleFromSeq",
                m.get("visibleFromSeq"),
                "nextSeq",
                list.isEmpty() ? null : list.get(list.size() - 1).get("conversationSeq"));
    }

    public Map<String, Object> acknowledge(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "conversationId"), seq = number(payload, "throughSeq");
        Map<String, Object> m = member(c, actor, id);
        if (seq > lng(m, "lastSeq") || seq < lng(m, "visibleFromSeq") - 1)
            throw error("INVALID_REQUEST");
        if (seq > 0) {
            List<Map<String, Object>> target =
                    rows(
                            c,
                            "SELECT sender_id FROM messages WHERE conversation_id=? AND conversation_seq=?",
                            id,
                            seq);
            if (target.isEmpty()) throw error("INVALID_REQUEST");
        }
        String greatest =
                c.getMetaData().getDatabaseProductName().equals("MySQL") ? "GREATEST" : "max";
        update(
                c,
                "UPDATE conversation_members SET last_delivered_seq="
                        + greatest
                        + "(last_delivered_seq,?)"
                        + (operation.equals("MESSAGE_READ")
                                ? ",last_read_seq=" + greatest + "(last_read_seq,?)"
                                : "")
                        + " WHERE id=?",
                operation.equals("MESSAGE_READ")
                        ? new Object[] {seq, seq, m.get("id")}
                        : new Object[] {seq, m.get("id")});
        ctx.event(c, "RECEIPT_UPDATED", "CONVERSATION", id, seq, recipients(c, id));
        return map("conversationId", id, "throughSeq", seq);
    }

    public Map<String, Object> conversations(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        Map<String, Object> result =
                ctx.orderedPage(
                        c,
                        actor,
                        "CONVERSATION_LIST",
                        payload,
                        "SELECT v.*,m.role,m.visible_from_seq,m.last_read_seq,m.last_delivered_seq,(SELECT count(*) FROM messages unread_message WHERE unread_message.conversation_id=v.id AND unread_message.sender_id<>m.user_id AND unread_message.conversation_seq>m.last_read_seq AND unread_message.conversation_seq>=m.visible_from_seq) AS unread,(SELECT latest.content FROM messages latest WHERE latest.conversation_id=v.id AND latest.conversation_seq>=m.visible_from_seq ORDER BY latest.conversation_seq DESC LIMIT 1) AS latest_preview FROM conversations v JOIN conversation_members m ON m.conversation_id=v.id WHERE m.user_id=? AND m.left_at IS NULL AND v.status='ACTIVE'",
                        "v.last_activity_at",
                        "lastActivityAt",
                        "v.id",
                        List.of(actor));
        for (Object raw : (List<?>) result.get("items")) {
            Map<String, Object> v = (Map<String, Object>) raw;
            long id = lng(v, "id");
            v.put("conversationId", id);
            try {
                sendPolicy(c, actor, id);
                v.put("canSend", true);
            } catch (SocialException e) {
                v.put("canSend", false);
            }
            if ("DIRECT".equals(v.get("kind"))) {
                long other =
                        lng(v, "directLowId") == actor
                                ? lng(v, "directHighId")
                                : lng(v, "directLowId");
                Map<String, Object> u = current(c, other);
                v.put("otherUserId", other);
                v.put("title", u.get("displayName"));
                v.put("otherUsername", u.get("username"));
            }
        }
        return result;
    }

    void receipts(Connection c, Map<String, Object> message) throws Exception {
        long conv = lng(message, "conversationId"),
                seq = lng(message, "conversationSeq"),
                sender = lng(message, "senderId");
        message.put("senderName", current(c, sender).get("displayName"));
        addAttachment(c, message);
        Map<String, Object> counts =
                one(
                        c,
                        "SELECT count(*) AS recipient_count,sum(CASE WHEN last_delivered_seq>=? THEN 1 ELSE 0 END) AS delivered_by_count,sum(CASE WHEN last_read_seq>=? THEN 1 ELSE 0 END) AS read_by_count FROM conversation_members WHERE conversation_id=? AND user_id<>? AND left_at IS NULL AND visible_from_seq<=?",
                        seq,
                        seq,
                        conv,
                        sender,
                        seq);
        message.putAll(counts);
        setReceiptStatus(message);
    }

    private void addAttachment(Connection c, Map<String, Object> message) throws Exception {
        List<Map<String, Object>> attachment =
                rows(
                        c,
                        "SELECT m.id,m.original_name,m.mime_type,m.actual_size,m.sha256 FROM media m JOIN media_bindings b ON b.media_id=m.id WHERE b.message_id=?",
                        message.get("id"));
        if (!attachment.isEmpty()) {
            Map<String, Object> file = attachment.get(0);
            if (ctx.imageModerationRequired)
                file.put(
                        "moderation",
                        ImageModerationService.read(c, String.valueOf(file.get("id"))));
            message.put("media", file);
            message.put("fileName", file.get("originalName"));
            message.put("size", file.get("actualSize"));
        }
    }

    private static void setReceiptStatus(Map<String, Object> message) {
        var counts = message;
        long read = counts.get("readByCount") == null ? 0 : lng(counts, "readByCount"),
                delivered =
                        counts.get("deliveredByCount") == null
                                ? 0
                                : lng(counts, "deliveredByCount");
        message.put("status", read > 0 ? "READ" : delivered > 0 ? "DELIVERED" : "STORED");
    }
}
