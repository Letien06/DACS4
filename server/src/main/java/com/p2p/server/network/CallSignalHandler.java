package com.p2p.server.network;

import com.p2p.common.social.WireMessage;
import com.p2p.server.database.SqlHelper;
import com.p2p.server.exception.SocialException;
import com.p2p.server.service.RequestFields;
import com.p2p.server.service.SocialService;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.*;

/** Validates call transitions and relays signalling on the existing TCP connections. */
public final class CallSignalHandler {
    private static final Logger LOG = Logger.getLogger(SocialServer.class.getName());

    private final SocialService service;
    private final Map<Long, ClientConnection> users;
    private final RateLimiter limits;
    private final AtomicBoolean closed;

    CallSignalHandler(
            SocialService service,
            Map<Long, ClientConnection> users,
            RateLimiter limits,
            AtomicBoolean closed) {
        this.closed = closed;
        this.service = service;
        this.users = users;
        this.limits = limits;
    }

    private enum CallAction {
        INVITE,
        ACCEPT,
        REJECT,
        BUSY,
        HANGUP
    }

    private record CallEndpoint(ClientConnection connection, long userId, String displayName) {
        String host() {
            return connection.socket.getInetAddress().getHostAddress();
        }
    }

    private static final class PeerCall {
        final UUID id;
        final long conversation;
        final boolean video;
        final CallEndpoint caller, callee;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        boolean accepted;

        PeerCall(
                UUID id,
                long conversation,
                boolean video,
                CallEndpoint caller,
                CallEndpoint callee) {
            this.id = id;
            this.conversation = conversation;
            this.video = video;
            this.caller = caller;
            this.callee = callee;
        }
    }

    private static final int MAX_RECENT_IDS = 4096;
    private static final String REQUIRED_FIELDS = "action,targetUserId,conversationId,callId";
    private final Map<Long, PeerCall> byUser = new HashMap<>();
    private final Map<UUID, Long> recentIds = new HashMap<>();

    public synchronized Map<String, Object> handle(
            ClientConnection connection, Map<String, Object> current, Map<String, Object> payload)
            throws Exception {
        CallAction action = CallAction.valueOf(String.valueOf(payload.get("action")));
        RequestFields.fields(
                payload,
                REQUIRED_FIELDS
                        + switch (action) {
                            case INVITE -> ",udpPort,videoPort,isVideo";
                            case ACCEPT -> ",udpPort,videoPort";
                            default -> "";
                        });
        long actor = SqlHelper.lng(current, "id");
        long target = positiveInteger(payload, "targetUserId");
        long conversation = positiveInteger(payload, "conversationId");
        String callId = RequestFields.text(payload, "callId", 36, false);
        UUID id = UUID.fromString(callId);
        if (actor == target || !id.toString().equalsIgnoreCase(payload.get("callId").toString()))
            throw RequestFields.error("INVALID_REQUEST");
        if (!available(connection, actor)) return undelivered("INACTIVE");
        try {
            if (action == CallAction.INVITE) limits.check("call-invite:" + actor, 8, 60000);
            else limits.check("call-action:" + actor, 30, 60000);
        } catch (SocialException e) {
            return undelivered(e.code());
        }

        ClientConnection targetConnection = users.get(target);
        CallEndpoint sender =
                new CallEndpoint(connection, actor, (String) current.get("displayName"));
        PeerCall call = byUser.get(actor);
        if (action == CallAction.INVITE) {
            boolean video = RequestFields.bool(payload, "isVideo");
            Map<String, Object> ports = ports(payload, video);
            if (!service.canCall(
                    actor,
                    connection.authVersion,
                    target,
                    targetConnection == null ? 0 : targetConnection.authVersion,
                    conversation)) return undelivered("INACTIVE");
            if (!available(targetConnection, target)) return undelivered("OFFLINE");
            if (call != null || byUser.containsKey(target)) return undelivered("BUSY");
            long now = System.nanoTime();
            pruneRecentIds(now);
            if (recentIds.containsKey(id)) return undelivered("INACTIVE");
            if (recentIds.size() >= MAX_RECENT_IDS) return undelivered("RATE_LIMITED");
            Map<String, Object> targetProfile = service.user(target);
            CallEndpoint recipient =
                    new CallEndpoint(
                            targetConnection, target, (String) targetProfile.get("displayName"));
            call = new PeerCall(id, conversation, video, sender, recipient);
            byUser.put(actor, call);
            byUser.put(target, call);
            // An active ID has no replay expiry until the call ends.
            recentIds.put(id, null);
            if (deliver(call, sender, recipient, action, ports)) return Map.of("delivered", true);
            remove(call);
            return undelivered("OFFLINE");
        }

        if (call == null || !call.id.equals(id) || call.conversation != conversation)
            return undelivered("INACTIVE");
        boolean fromCaller = call.caller.connection == connection;
        CallEndpoint recipient = fromCaller ? call.callee : call.caller;
        if ((!fromCaller && call.callee.connection != connection) || recipient.userId != target)
            return undelivered("INACTIVE");
        if (System.nanoTime() - call.deadline >= 0) {
            end(call, "TIMEOUT");
            return undelivered("INACTIVE");
        }
        if (action != CallAction.HANGUP && (fromCaller || call.accepted))
            return undelivered("INACTIVE");
        Map<String, Object> details =
                action == CallAction.ACCEPT ? ports(payload, call.video) : Map.of();
        if (!available(targetConnection, target) || targetConnection != recipient.connection) {
            end(call, "DISCONNECTED");
            return undelivered("OFFLINE");
        }
        if (!service.canCall(
                actor,
                connection.authVersion,
                target,
                targetConnection.authVersion,
                conversation)) {
            end(call, "INACTIVE");
            return undelivered("INACTIVE");
        }
        if (action == CallAction.ACCEPT) {
            call.accepted = true;
            call.deadline = System.nanoTime() + TimeUnit.HOURS.toNanos(4);
        } else {
            remove(call);
        }
        if (deliver(call, sender, recipient, action, details)) return Map.of("delivered", true);
        remove(call);
        return undelivered("OFFLINE");
    }

    private long positiveInteger(Map<String, Object> payload, String key) throws SocialException {
        Object value = payload.get(key);
        if (!(value instanceof Integer || value instanceof Long)
                || ((Number) value).longValue() <= 0) throw RequestFields.error("INVALID_REQUEST");
        return ((Number) value).longValue();
    }

    private Map<String, Object> ports(Map<String, Object> payload, boolean video)
            throws SocialException {
        long audio = positiveInteger(payload, "udpPort");
        long camera = video ? positiveInteger(payload, "videoPort") : 0;
        Object voicePort = payload.get("videoPort");
        boolean invalidVoicePort =
                !video
                        && payload.containsKey("videoPort")
                        && !Integer.valueOf(0).equals(voicePort)
                        && !Long.valueOf(0).equals(voicePort);
        if (audio > 65535 || camera > 65535 || audio == camera || invalidVoicePort)
            throw RequestFields.error("INVALID_REQUEST");
        return Map.of("udpPort", audio, "videoPort", camera);
    }

    private boolean available(ClientConnection connection, long user) {
        return connection != null
                && users.get(user) == connection
                && !connection.dead.get()
                && !connection.revoked.get()
                && !connection.draining;
    }

    private Map<String, Object> undelivered(String reason) {
        return Map.of("delivered", false, "reason", reason);
    }

    private boolean deliver(
            PeerCall call,
            CallEndpoint sender,
            CallEndpoint recipient,
            CallAction action,
            Map<String, Object> details) {
        if (!available(recipient.connection, recipient.userId)) return false;
        Map<String, Object> event =
                RequestFields.map(
                        "action",
                        action.name(),
                        "callId",
                        call.id.toString(),
                        "conversationId",
                        call.conversation,
                        "targetUserId",
                        recipient.userId,
                        "senderId",
                        sender.userId,
                        "senderHost",
                        sender.host(),
                        "callerName",
                        sender.displayName,
                        "isVideo",
                        call.video);
        event.putAll(details);
        try {
            recipient.connection.send(WireMessage.event("CALL_SIGNAL", event));
            return true;
        } catch (IOException e) {
            recipient.connection.close();
            return false;
        }
    }

    private void remove(PeerCall call) {
        if (byUser.remove(call.caller.userId, call)) {
            byUser.remove(call.callee.userId, call);
            recentIds.put(call.id, System.nanoTime() + TimeUnit.MINUTES.toNanos(5));
        }
    }

    private void end(PeerCall call, String reason) {
        remove(call);
        Map<String, Object> details = Map.of("reason", reason);
        deliver(call, call.caller, call.callee, CallAction.HANGUP, details);
        deliver(call, call.callee, call.caller, CallAction.HANGUP, details);
    }

    private void pruneRecentIds(long now) {
        recentIds.values().removeIf(deadline -> deadline != null && now - deadline >= 0);
    }

    synchronized void disconnected(ClientConnection connection, long actor) {
        PeerCall call = byUser.get(actor);
        if (call != null
                && (call.caller.connection == connection || call.callee.connection == connection))
            end(call, "DISCONNECTED");
    }

    synchronized void expire() {
        if (closed.get()) return;
        long now = System.nanoTime();
        pruneRecentIds(now);
        for (PeerCall call : new HashSet<>(byUser.values())) {
            if (byUser.get(call.caller.userId) != call) continue;
            try {
                if (now - call.deadline >= 0) end(call, "TIMEOUT");
                else if (!service.canCall(
                        call.caller.userId,
                        call.caller.connection.authVersion,
                        call.callee.userId,
                        call.callee.connection.authVersion,
                        call.conversation)) end(call, "INACTIVE");
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Could not verify call authorization", e);
            }
        }
    }
}
