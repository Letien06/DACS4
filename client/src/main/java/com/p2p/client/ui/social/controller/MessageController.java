package com.p2p.client.ui.social.controller;

import com.p2p.client.ui.social.model.ChatState;
import com.p2p.client.ui.social.model.PendingMessage;
import com.p2p.client.ui.social.model.SessionState;
import com.p2p.client.ui.social.service.RequestService;
import com.p2p.client.network.social.RemoteException;
import com.p2p.client.network.social.SocialClient;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.of;
import static com.p2p.client.ui.social.Values.rows;

/** History, receipts, send and retry. A retry reuses the original message ID and idempotency key. */
public final class MessageController {
    public interface Output {
        void renderMessages(boolean scroll);
        void clearInput();
        void info(String message);
        boolean isActive();
    }

    private final SessionState session;
    private final ChatState chat;
    private final RequestService requests;
    private final ExecutorService workers;
    private final Output output;

    public MessageController(SessionState session, ChatState chat, RequestService requests,
                      ExecutorService workers, Output output) {
        this.session = session;
        this.chat = chat;
        this.requests = requests;
        this.workers = workers;
        this.output = output;
    }

    public void loadHistory(boolean older) {
        long cid = chat.activeConversation();
        if (cid == 0) return;
        Map<String, Object> p = of("conversationId", cid, "limit", 50);
        if (older && chat.earliestSeq() > 0) p.put("beforeSeq", chat.earliestSeq());
        requests.query("MESSAGE_HISTORY", p, r -> {
            if (chat.activeConversation() != cid) return;
            for (Map<String, Object> m : rows(r.get("items"))) chat.upsertMessage(m);
            chat.advanceLatestSeq(num(r, "latestSeq"));
            output.renderMessages(!older);
            ackMessages();
        });
    }

    public void syncChat(long cid) {
        if (cid != chat.activeConversation()) return;
        requests.query("MESSAGE_HISTORY", of("conversationId", cid, "afterSeq", chat.latestSeq(), "limit", 100), r -> {
            if (cid != chat.activeConversation()) return;
            for (Map<String, Object> m : rows(r.get("items"))) chat.upsertMessage(m);
            output.renderMessages(false);
            ackMessages();
        });
    }

    public void ackMessages() {
        if (!session.authenticated() || chat.latestSeq() <= 0 || chat.activeConversation() <= 0) return;
        long cid = chat.activeConversation();
        long seq = chat.messages().values().stream().mapToLong(m -> num(m, "conversationSeq", "seq")).max().orElse(0);
        if (seq == 0) return;
        requests.mutate("MESSAGE_DELIVERED", of("conversationId", cid, "throughSeq", seq), null, r -> {});
        if (output.isActive()) requests.mutate("MESSAGE_READ", of("conversationId", cid, "throughSeq", seq), null, r -> {});
    }

    public void sendMessage(long cid, String mediaId, String content) {
        if (content.length() > 4000) {
            output.info("Tin nhắn tối đa 4.000 ký tự.");
            return;
        }
        if (content.isBlank() && mediaId == null) return;
        if (!session.authenticated()) {
            output.info("Phiên đã kết thúc. Vui lòng đăng nhập lại.");
            return;
        }
        if (chat.pendingMessages().size() >= 50) {
            output.info("Có 50 tin chưa xác định kết quả. Vui lòng thử lại các tin đó trước.");
            return;
        }
        String stableId = UUID.randomUUID().toString();
        PendingMessage p = new PendingMessage(cid, stableId, UUID.randomUUID().toString(), content, mediaId);
        chat.queue(p);
        if (chat.activeConversation() == cid) {
            output.clearInput();
            output.renderMessages(true);
        }
        submitMessage(p);
    }

    private void submitMessage(PendingMessage p) {
        p.setStatus("Đang gửi…");
        SocialClient requestedClient = session.client();
        CompletableFuture.supplyAsync(() -> requests.blocking(requestedClient, "MESSAGE_SEND",
                of("conversationId", p.conversationId, "clientMessageId", p.clientId, "content", p.content, "mediaId", p.mediaId), p.key), workers).whenComplete((ack, error) -> RequestService.invoke(() -> {
            if (session.client() != requestedClient) return;
            if (error != null) {
                p.setStatus((RequestService.unwrap(error) instanceof RemoteException ? "Không gửi được · " : "Chưa xác định · ") + RequestService.friendly(error));
                if (chat.activeConversation() == p.conversationId) output.renderMessages(false);
                return;
            }
            Map<String, Object> msg = map(ack.get("message"));
            if (msg.isEmpty()) msg = new LinkedHashMap<>(ack);
            msg.putIfAbsent("content", p.content);
            msg.putIfAbsent("senderId", id(session.currentUser(), "user"));
            msg.putIfAbsent("conversationId", p.conversationId);
            msg.putIfAbsent("clientMessageId", p.clientId);
            if (p.mediaId != null) msg.putIfAbsent("mediaId", p.mediaId);
            msg.putIfAbsent("status", "STORED");
            chat.removePending(p.clientId);
            if (chat.activeConversation() == p.conversationId) {
                chat.upsertMessage(msg);
                output.renderMessages(false);
            }
        }));
    }

    public void retryMessage(PendingMessage p) {
        SocialClient requestedClient = session.client();
        CompletableFuture.supplyAsync(() -> requests.blocking(requestedClient, "MESSAGE_LOOKUP", of("clientMessageId", p.clientId), null), workers).whenComplete((found, error) -> RequestService.invoke(() -> {
            if (session.client() != requestedClient) return;
            if (error == null) {
                Map<String, Object> m = map(found.get("message"));
                if (m.isEmpty()) m = found;
                chat.removePending(p.clientId);
                if (chat.activeConversation() == p.conversationId) {
                    chat.upsertMessage(m);
                    output.renderMessages(false);
                }
            } else if (RequestService.unwrap(error) instanceof RemoteException r && "NOT_FOUND".equals(r.getCode())) {
                submitMessage(p);
            } else {
                p.setStatus("Tra cứu thất bại · " + RequestService.friendly(error));
                output.renderMessages(false);
            }
        }));
    }
}
