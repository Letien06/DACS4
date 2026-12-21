package com.p2p.server.network;

import com.p2p.common.social.WireMessage;
import com.p2p.server.exception.SocialException;
import com.p2p.server.service.SocialService;

import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.*;

/** Publishes committed outbox events to currently connected recipients. */
final class EventDispatcher {
    private static final Logger LOG = Logger.getLogger(SocialServer.class.getName());

    private final SocialService service;
    private final Map<Long, ClientConnection> users;
    private final AtomicBoolean closed;
    private final Consumer<ClientConnection> revoke;

    EventDispatcher(
            SocialService service,
            Map<Long, ClientConnection> users,
            AtomicBoolean closed,
            Consumer<ClientConnection> revoke) {
        this.service = service;
        this.users = users;
        this.closed = closed;
        this.revoke = revoke;
    }

    void dispatchEvents() {
        if (closed.get()) return;
        try {
            List<Map<String, Object>> events = service.pendingEvents(100);
            List<String> done = new ArrayList<>();
            for (Map<String, Object> e : events) {
                String type = String.valueOf(e.get("type")),
                        eventId = String.valueOf(e.get("eventId"));
                long resource = ((Number) e.get("aggregateId")).longValue(),
                        revision = ((Number) e.get("aggregateVersion")).longValue();
                Set<Long> audience = new HashSet<>();
                if (e.get("audience") instanceof List<?> ids)
                    for (Object id : ids) audience.add(((Number) id).longValue());
                if (Set.of("POST_INVALIDATED", "COMMENT_INVALIDATED", "LIKE_INVALIDATED")
                        .contains(type))
                    for (ClientConnection c : users.values())
                        if (c.postWatches.contains(resource)) audience.add(c.userId);
                for (long actor : audience) {
                    ClientConnection c = users.get(actor);
                    if (c == null) continue;
                    if (type.equals("SESSION_REVOKED")) {
                        if (c.authVersion < revision) {
                            SocialServer.safeSend(
                                    c,
                                    WireMessage.event(
                                            type, Map.of("userId", actor, "authVersion", revision)),
                                    Map.of());
                            revoke.accept(c);
                            c.drainAndClose();
                        }
                        continue;
                    }
                    try {
                        Map<String, Object> p =
                                service.eventPayload(actor, type, resource, revision);
                        WireMessage event = WireMessage.event(type, p);
                        event.setEventId(eventId);
                        c.send(event);
                    } catch (SocialException ignored) {
                    } catch (IOException deliveryFailure) {
                        c.close();
                    }
                }
                done.add(eventId);
            }
            if (!done.isEmpty()) service.markEventsDispatched(done);
        } catch (Exception e) {
            if (!closed.get()) LOG.log(Level.WARNING, "Outbox dispatch failed", e);
        }
    }
}
