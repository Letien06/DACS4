package com.p2p.server.controller;

import com.p2p.common.social.WireMessage;
import com.p2p.server.exception.SocialException;
import com.p2p.server.network.RateLimiter;
import com.p2p.server.network.SocialServer;
import com.p2p.server.service.SocialService;

import java.util.List;
import java.util.Map;

final class FriendController {
    private final SocialService service;
    private final SocialServer server;
    private final RateLimiter limits;

    FriendController(SocialServer server, RateLimiter limits) {
        this.server = server;
        this.service = server.service();
        this.limits = limits;
    }

    static boolean supports(String type) {
        return type.startsWith("FRIEND_")
                || type.startsWith("BLOCK_")
                || type.equals("RELATION_LIST")
                || type.equals("PRESENCE_GET");
    }

    Map<String, Object> handle(long actor, WireMessage request) throws Exception {
        String type = request.getType();
        if (type.equals("FRIEND_REQUEST")) limits.check("friends:" + actor, 20, 3600000);
        Map<String, Object> result =
                service.execute(actor, type, request.getPayload(), request.getIdempotencyKey());
        decoratePresence(actor, type, result);
        return result;
    }

    private void decoratePresence(long actor, String type, Map<String, Object> result)
            throws Exception {
        if (type.equals("PRESENCE_GET") && result.get("items") instanceof List<?> items)
            for (Object o : items)
                if (o instanceof Map<?, ?> raw) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = (Map<String, Object>) raw;
                    m.put("online", server.isOnline(((Number) m.get("userId")).longValue()));
                }
        if (type.equals("RELATION_LIST") && result.get("items") instanceof List<?> items)
            for (Object o : items)
                if (o instanceof Map<?, ?> raw) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = (Map<String, Object>) raw;
                    long a = ((Number) m.get("lowUserId")).longValue(),
                            b = ((Number) m.get("highUserId")).longValue(),
                            target = a == actor ? b : a;
                    if ("ACCEPTED".equals(m.get("status"))) {
                        m.put("online", server.isOnline(target));
                        m.put("asOf", System.currentTimeMillis());
                    }
                    try {
                        m.put(
                                "otherUser",
                                service.execute(
                                        actor,
                                        "PROFILE_GET",
                                        Map.of("targetUserId", target),
                                        null));
                    } catch (SocialException ignored) {
                    }
                }
    }
}
