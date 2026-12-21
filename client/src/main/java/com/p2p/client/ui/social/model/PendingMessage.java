package com.p2p.client.ui.social.model;

/** One outgoing message, including the stable identifiers needed to resolve uncertain sends. */
public final class PendingMessage {
    public final long conversationId;
    public final String clientId, key, content;
    public final String mediaId;
    private String status = "Đang gửi…";

    public PendingMessage(long c, String id, String key, String content, String mediaId) {
        conversationId = c;
        clientId = id;
        this.key = key;
        this.content = content;
        this.mediaId = mediaId;
    }

    public String status() { return status; }
    public void setStatus(String status) { this.status = status; }
}
