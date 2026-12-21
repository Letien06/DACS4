package com.p2p.server.controller;

import com.p2p.common.social.WireMessage;
import com.p2p.server.exception.SocialException;
import com.p2p.server.network.ClientConnection;
import com.p2p.server.network.RateLimiter;
import com.p2p.server.network.SocialServer;
import com.p2p.server.service.SocialService;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Semaphore;

final class AuthController {
    private final SocialServer server;
    private final SocialService service;
    private final RateLimiter limits;
    private final Semaphore authWorkers = new Semaphore(4);

    AuthController(SocialServer server, RateLimiter limits) {
        this.server = server;
        this.service = server.service();
        this.limits = limits;
    }

    void authenticate(ClientConnection c, WireMessage request) throws Exception {
        String type = request.getType();
        Map<String, Object> p = request.getPayload();
        if (c.userId() != 0) throw new SocialException("INVALID_STATE", "Đã đăng nhập");
        String ip = c.remoteHost(),
                username =
                        String.valueOf(p.getOrDefault("username", ""))
                                .trim()
                                .toLowerCase(Locale.ROOT);
        limits.check("auth-ip:" + ip, 30, 60000);
        limits.check("auth-user:" + username, 5, 60000);
        if (!authWorkers.tryAcquire())
            throw new SocialException(
                    "SERVER_BUSY", "Đang xử lý nhiều lượt đăng nhập, vui lòng thử lại");
        Map<String, Object> user;
        try {
            if (type.equals("AUTH_REGISTER")) {
                c.send(WireMessage.response(request, service.register(p)));
                return;
            }
            user = service.login(p);
        } finally {
            authWorkers.release();
        }
        long id = ((Number) user.get("id")).longValue();
        server.signIn(c, user);
        Map<String, Object> login = new LinkedHashMap<>(server.rotateUdp(c));
        login.put("user", user);
        login.put("udp", new LinkedHashMap<>(login));
        login.put("serverTime", System.currentTimeMillis());
        c.send(WireMessage.response(request, login));
        server.presenceChanged(id);
    }
}
