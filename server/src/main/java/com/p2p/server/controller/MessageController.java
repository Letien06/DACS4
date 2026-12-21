package com.p2p.server.controller;

import com.p2p.common.social.WireMessage;
import com.p2p.server.network.RateLimiter;
import com.p2p.server.service.SocialService;

import java.util.Map;

final class MessageController {
    private final SocialService service;
    private final RateLimiter limits;

    MessageController(SocialService service, RateLimiter limits) {
        this.service = service;
        this.limits = limits;
    }

    static boolean supports(String type) {
        return type.startsWith("MESSAGE_") || type.startsWith("CONVERSATION_");
    }

    Map<String, Object> handle(long actor, WireMessage request) throws Exception {
        String type = request.getType();
        if (type.equals("MESSAGE_SEND")) limits.check("messages:" + actor, 60, 60000);
        return service.execute(actor, type, request.getPayload(), request.getIdempotencyKey());
    }
}
