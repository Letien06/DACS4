package com.p2p.client.ui.social.model;

import java.util.LinkedHashMap;
import java.util.Map;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.str;

/** Message cache and pending sends. Merge acknowledgements and events without losing read receipts. */
public final class ChatState {
    private long pendingOwnerId;

    private long activeConversation;
    private long earliestSeq, latestSeq;

    private Map<String, Object> activeConversationData = new LinkedHashMap<>();
    private final LinkedHashMap<Long, Map<String, Object>> messages = new LinkedHashMap<>();
    private final LinkedHashMap<String, PendingMessage> pendingMessages = new LinkedHashMap<>();

    public void upsertMessage(Map<String, Object> m) {
        long seq = num(m, "conversationSeq", "seq"), mid = id(m, "message");
        if (mid == 0) mid = seq;
        if (mid == 0) return;
        Map<String, Object> merged = new LinkedHashMap<>(messages.getOrDefault(mid, Map.of()));
        String previousStatus = str(merged, "status");
        merged.putAll(m);
        if (statusRank(previousStatus) > statusRank(str(merged, "status"))) merged.put("status", previousStatus);
        messages.put(mid, merged);
        if (earliestSeq == 0 || seq < earliestSeq) earliestSeq = seq;
        latestSeq = Math.max(latestSeq, seq);
        String clientId = str(m, "clientMessageId");
        pendingMessages.remove(clientId);
        while (messages.size() > 200) messages.remove(messages.keySet().iterator().next());
    }

    private int statusRank(String s) {
        return switch (s) {
            case "READ" -> 3;
            case "DELIVERED" -> 2;
            case "STORED" -> 1;
            default -> 0;
        };
    }

    public void openConversation(long id, Map<String, Object> data) {
        activeConversation = id;
        activeConversationData = new LinkedHashMap<>(data);
        earliestSeq = latestSeq = 0;
    }

    public void leaveConversation() {
        activeConversation = 0;
        messages.clear();
    }

    public long activeConversation() { return activeConversation; }
    public long earliestSeq() { return earliestSeq; }
    public long latestSeq() { return latestSeq; }
    public void advanceLatestSeq(long seq) { latestSeq = Math.max(latestSeq, seq); }

    public Map<Long, Map<String, Object>> messages() {
        return java.util.Collections.unmodifiableMap(messages);
    }

    public void clearMessages() { messages.clear(); }

    public Map<String, PendingMessage> pendingMessages() {
        return java.util.Collections.unmodifiableMap(pendingMessages);
    }

    public void queue(PendingMessage message) { pendingMessages.put(message.clientId, message); }
    public void removePending(String clientId) { pendingMessages.remove(clientId); }
    public void clearPending() { pendingMessages.clear(); }
    public long pendingOwnerId() { return pendingOwnerId; }
    public void setPendingOwnerId(long userId) { pendingOwnerId = userId; }
}
