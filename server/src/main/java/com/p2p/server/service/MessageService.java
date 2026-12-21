package com.p2p.server.service;

import static com.p2p.server.database.SqlHelper.*;
import static com.p2p.server.service.AccessPolicy.*;
import static com.p2p.server.service.RequestFields.*;

import com.p2p.server.exception.SocialException;
import com.p2p.server.repository.MessageRepository;

import java.sql.*;
import java.util.*;

/** Direct conversations, message history, delivery and read receipts. */
public final class MessageService {
    private final ServiceContext ctx;

    public MessageService(ServiceContext ctx) {
        this.ctx = ctx;
    }

    public Map<String, Object> message(Connection c, long actor, long id) throws Exception {
        Map<String, Object> r = MessageRepository.getById(c, id);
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
                MessageRepository.findDirect(c, Math.min(actor, b), Math.max(actor, b));
        long id;
        if (existing.isEmpty()) {
            id =
                    MessageRepository.createDirect(
                            c, Math.min(actor, b), Math.max(actor, b), now(), now());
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
        List<Map<String, Object>> old = MessageRepository.findByClientId(c, actor, clientMessageId);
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
        MessageRepository.advanceSequence(c, now(), conversationId);
        long sequence = lng(MessageRepository.currentSequence(c, conversationId), "lastSeq");
        long messageId =
                MessageRepository.create(
                        c,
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
        Map<String, Object> r = MessageRepository.lookupId(c, actor, client);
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
        var list =
                MessageRepository.history(c, after, id, lng(m, "visibleFromSeq"), bound, limit + 1);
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
            List<Map<String, Object>> target = MessageRepository.senderAt(c, id, seq);
            if (target.isEmpty()) throw error("INVALID_REQUEST");
        }
        MessageRepository.recordReceipt(c, operation.equals("MESSAGE_READ"), seq, m.get("id"));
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
                        MessageRepository.CONVERSATIONS,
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
        Map<String, Object> counts = MessageRepository.receiptCounts(c, seq, conv, sender);
        message.putAll(counts);
        setReceiptStatus(message);
    }

    private void addAttachment(Connection c, Map<String, Object> message) throws Exception {
        List<Map<String, Object>> attachment = MessageRepository.attachments(c, message.get("id"));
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
