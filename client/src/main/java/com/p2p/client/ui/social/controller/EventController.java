package com.p2p.client.ui.social.controller;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.view.PeopleView;
import com.p2p.client.network.social.SocialClient;
import com.p2p.common.social.WireMessage;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static com.p2p.client.ui.social.Values.bool;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.of;
import static com.p2p.client.ui.social.Values.rows;
import static com.p2p.client.ui.social.Values.str;

/** Routes server events on the Swing event thread and rechecks access after membership changes. */
public final class EventController {
    private final SocialWindow app;

    public EventController(SocialWindow app) {
        this.app = app;
        countRefresh = new javax.swing.Timer(20000, e -> {
            if (app.session().authenticated()) refreshCount();
        });
        eventRefresh = new javax.swing.Timer(400, e -> {
            if (app.session().authenticated()) app.refreshCurrent();
        });
        eventRefresh.setRepeats(false);
    }

    private final javax.swing.Timer countRefresh;
    private final javax.swing.Timer eventRefresh;

    public void refreshCount() {
        if (!app.session().authenticated()) return;
        app.requests().query("NOTIFICATION_COUNT", of(), r -> {
            if (app.shell().hasNotificationNav()) {
                long unread = num(r, "unreadCount", "count");
                app.shell().setNotificationBadge((int) Math.min(Integer.MAX_VALUE, Math.max(0, unread)));
            }
        });
    }

    public void onEvent(WireMessage event) {
        if (!app.session().authenticated()) return;
        String type = event.getType();
        Map<String, Object> p = event.getPayload();
        if ("CALL_SIGNAL".equals(type)) {
            app.calls().onSignal(p);
            return;
        }
        if (Set.of("PROFILE_INVALIDATED", "RELATION_CHANGED", "POST_INVALIDATED", "CONVERSATION_INVALIDATED").contains(type)) {
            app.thumbnails().clear();
        }
        if ("PROFILE_INVALIDATED".equals(type) && num(p, "userId") == id(app.session().currentUser(), "user") && app.session().authenticated()) {
            app.requests().query("PROFILE_GET", of("targetUserId", id(app.session().currentUser(), "user")), app.shell()::updateSelf);
        }
        if ("SESSION_REVOKED".equals(type) || "SERVER_STOPPING".equals(type)) {
            app.sessions().disconnected(null);
            return;
        }
        if ("NOTIFICATION_CHANGED".equals(type)) refreshCount();
        if ("PRESENCE_CHANGED".equals(type) && "people".equals(app.view())) {
            PeopleView.updatePresence(app.body(), num(p, "userId"), bool(p, "online"), num(p, "asOf"));
            return;
        }
        if ("PRESENCE_CHANGED".equals(type) || "RELATION_CHANGED".equals(type) || "CONVERSATION_INVALIDATED".equals(type) || "GROUP_INVITE_CHANGED".equals(type)) {
            if ("RELATION_CHANGED".equals(type) || "CONVERSATION_INVALIDATED".equals(type)) app.conversations().invalidateConversationRail();
            else app.conversations().scheduleRefresh();
        }
        if ("MESSAGE_CREATED".equals(type)) {
            Map<String, Object> m = map(p.get("message"));
            if (m.isEmpty()) m = p;
            if (app.chat().activeConversation() == num(m, "conversationId")) {
                app.chat().upsertMessage(m);
                app.renderer().renderMessages(false);
                app.messaging().ackMessages();
            }
            app.conversations().scheduleRefresh();
            return;
        }
        if ("RECEIPT_UPDATED".equals(type) && app.chat().activeConversation() == num(p, "conversationId")) {
            List<Map<String, Object>> receipts = rows(p.get("receipts"));
            if (receipts.isEmpty()) receipts = List.of(p);
            for (Map<String, Object> m : app.chat().messages().values()) {
                if (num(m, "senderId") != id(app.session().currentUser(), "user")) continue;
                long seq = num(m, "conversationSeq", "seq"), read = 0, delivered = 0;
                for (Map<String, Object> receipt : receipts) {
                    if (num(receipt, "actorId") == id(app.session().currentUser(), "user")) continue;
                    if (seq <= num(receipt, "readThroughSeq", "readSeq")) read++;
                    if (seq <= num(receipt, "deliveredThroughSeq", "deliveredSeq")) delivered++;
                }
                m.put("readByCount", read);
                m.put("deliveredByCount", delivered);
                if (read > 0) m.put("status", "READ");
                else if (delivered > 0) m.put("status", "DELIVERED");
            }
            app.renderer().renderMessages(false);
            app.conversations().scheduleRefresh();
            return;
        }
        if (Set.of("RELATION_CHANGED", "POST_INVALIDATED", "COMMENT_INVALIDATED", "LIKE_INVALIDATED", "PROFILE_INVALIDATED", "CONVERSATION_INVALIDATED", "GROUP_INVITE_CHANGED", "PRESENCE_CHANGED", "NOTIFICATION_CHANGED").contains(type)) {
            if ("chat".equals(app.view()) && ("RELATION_CHANGED".equals(type) || "CONVERSATION_INVALIDATED".equals(type))) {
                long cid = app.chat().activeConversation();
                app.chat().clearMessages();
                app.chatView().showAccessCheck();
                recheckConversationAfterAcl(cid, null, 0, app.generation(), app.session().client());
                return;
            }
            eventRefresh.restart();
        }
    }

    private void recheckConversationAfterAcl(long cid, String cursor, int page, long session, SocialClient expected) {
        if (!app.session().authenticated() || app.session().client() != expected || app.generation() != session || !"chat".equals(app.view()) || app.chat().activeConversation() != cid) return;
        if (page >= 40) { app.conversations().showConversations(); return; }
        Map<String, Object> request = of("limit", 50);
        if (cursor != null && !cursor.isBlank()) request.put("cursor", cursor);
        app.requests().query("CONVERSATION_LIST", request, result -> {
            if (!app.session().authenticated() || app.session().client() != expected || app.generation() != session || !"chat".equals(app.view()) || app.chat().activeConversation() != cid) return;
            Map<String, Object> found = rows(result.get("items")).stream().filter(c -> id(c, "conversation") == cid).findFirst().orElse(null);
            if (found != null) app.chatView().openChat(found);
            else {
                String next = str(result, "nextCursor", "cursor");
                if (next.isBlank()) app.conversations().showConversations();
                else recheckConversationAfterAcl(cid, next, page + 1, session, expected);
            }
        });
    }

    public void startCountRefresh() { countRefresh.start(); }
    void stopCountRefresh() { countRefresh.stop(); }
    public void stopTimers() {
        countRefresh.stop();
        eventRefresh.stop();
    }
}
