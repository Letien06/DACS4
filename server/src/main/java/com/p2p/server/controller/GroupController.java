package com.p2p.server.controller;

import com.p2p.common.social.WireMessage;
import com.p2p.server.service.SocialService;

import java.util.Map;

final class GroupController {
    private final SocialService service;

    GroupController(SocialService service) {
        this.service = service;
    }

    static boolean supports(String type) {
        return type.startsWith("GROUP_");
    }

    Map<String, Object> handle(long actor, WireMessage request) throws Exception {
        String type = request.getType();
        return service.execute(actor, type, request.getPayload(), request.getIdempotencyKey());
    }
}
