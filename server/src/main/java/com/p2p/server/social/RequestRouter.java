package com.p2p.server.social;

import com.p2p.common.social.WireCodec;
import com.p2p.common.social.WireMessage;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;

/** Validates the wire envelope and the session before routing each TCP command. */
final class RequestRouter {
    private final SocialServer server;
    private final SocialService service;
    private final Map<Long, ClientConnection> users;
    private final CallSignalHandler calls;
    private final RateLimiter limits;
    private final MediaTransferHandler mediaHandler;
    private final Semaphore authWorkers = new Semaphore(4);

    RequestRouter(
            SocialServer server,
            Map<Long, ClientConnection> users,
            CallSignalHandler calls,
            RateLimiter limits,
            MediaTransferHandler mediaHandler) {
        this.server = server;
        this.service = server.service();
        this.users = users;
        this.calls = calls;
        this.limits = limits;
        this.mediaHandler = mediaHandler;
    }

    private static final Logger LOG = Logger.getLogger(SocialServer.class.getName());

    private Map<String, Object> hello() {
        Map<String, Boolean> capabilities = new LinkedHashMap<>();
        for (String s :
                List.of(
                        "auth",
                        "profiles",
                        "relations",
                        "posts",
                        "directChat",
                        "media",
                        "notifications",
                        "udpDiscovery",
                        "groups",
                        "receipts",
                        "udpTyping",
                        "moderation",
                        "transferResume",
                        "p2pCalls")) capabilities.put(s, true);
        return Map.of(
                "selectedVersion",
                2,
                "serverId",
                "social-java-v2",
                "serverTime",
                System.currentTimeMillis(),
                "heartbeatIntervalMs",
                15000,
                "capabilities",
                capabilities,
                "limits",
                Map.of(
                        "maxFrameBytes",
                        WireCodec.MAX_FRAME_BYTES,
                        "pageSize",
                        20,
                        "maxPageSize",
                        50,
                        "imageMaxBytes",
                        5242880,
                        "fileMaxBytes",
                        26214400));
    }

    void handle(ClientConnection c, WireMessage request) {
        try {
            if (!"REQUEST".equals(request.getKind())
                    || request.getRequestId() == null
                    || request.getType() == null)
                throw new SocialException("INVALID_REQUEST", "Invalid request envelope");
            UUID.fromString(request.getRequestId());
            if (request.getProtocolVersion() != 2) {
                c.sendLast(
                        WireMessage.failure(
                                request, "VERSION_UNSUPPORTED", "Chỉ hỗ trợ giao thức v2"));
                return;
            }
            Map<String, Object> p = request.getPayload();
            String type = request.getType();
            if (type.equals("HELLO")) {
                if (c.negotiated)
                    throw new SocialException("INVALID_STATE", "Đã thương lượng phiên bản");
                if (!(p.get("supportedVersions") instanceof List<?> versions)
                        || versions.stream()
                                .noneMatch(v -> v instanceof Number n && n.intValue() == 2)) {
                    c.sendLast(
                            WireMessage.failure(
                                    request, "VERSION_UNSUPPORTED", "Không có phiên bản chung"));
                    return;
                }
                c.negotiated = true;
                c.send(WireMessage.response(request, hello()));
                return;
            }
            if (!c.negotiated) throw new SocialException("UNAUTHENTICATED", "Cần HELLO trước");
            if (type.equals("PING")) {
                c.send(
                        WireMessage.response(
                                request,
                                Map.of(
                                        "nonce",
                                        String.valueOf(p.getOrDefault("nonce", "")),
                                        "serverTime",
                                        System.currentTimeMillis())));
                return;
            }
            if (type.equals("AUTH_REGISTER") || type.equals("AUTH_LOGIN")) {
                if (c.userId != 0) throw new SocialException("INVALID_STATE", "Đã đăng nhập");
                String ip = c.socket.getInetAddress().getHostAddress(),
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
                synchronized (users) {
                    if (c.dead.get() || c.revoked.get())
                        throw new EOFException("Connection closed during authentication");
                    ClientConnection previous = users.get(id);
                    if (previous != null && !previous.dead.get())
                        throw new SocialException(
                                "ALREADY_SIGNED_IN", "Tài khoản đang đăng nhập ở phiên khác");
                    c.userId = id;
                    c.authVersion = ((Number) user.get("authVersion")).longValue();
                    users.put(id, c);
                }
                c.socket.setSoTimeout(45000);
                Map<String, Object> login = new LinkedHashMap<>(server.rotateUdp(c));
                login.put("user", user);
                login.put("udp", new LinkedHashMap<>(login));
                login.put("serverTime", System.currentTimeMillis());
                c.send(WireMessage.response(request, login));
                server.presenceChanged(id);
                return;
            }
            if (c.userId == 0) throw new SocialException("UNAUTHENTICATED", "Cần đăng nhập");
            Map<String, Object> current = service.user(c.userId);
            if (!"ACTIVE".equals(current.get("status"))
                    || ((Number) current.get("authVersion")).longValue() != c.authVersion) {
                c.sendLast(WireMessage.failure(request, "UNAUTHENTICATED", "Phiên đã bị thu hồi"));
                server.revoke(c);
                return;
            }
            if (type.equals("AUTH_LOGOUT")) {
                server.revoke(c);
                c.sendLast(WireMessage.response(request, Map.of("loggedOut", true)));
                return;
            }
            if (type.equals("UDP_SESSION_REFRESH")) {
                c.send(WireMessage.response(request, server.rotateUdp(c)));
                return;
            }
            if (!type.equals("MEDIA_UPLOAD_CHUNK") && !type.equals("MEDIA_DOWNLOAD_ACK"))
                limits.check("requests:" + c.userId, 180, 60000);
            if (type.equals("CALL_SIGNAL")) {
                c.send(WireMessage.response(request, calls.handle(c, current, p)));
                return;
            }
            if (type.equals("MESSAGE_SEND")) limits.check("messages:" + c.userId, 60, 60000);
            if (type.equals("POST_CREATE")) limits.check("posts:" + c.userId, 10, 60000);
            if (type.equals("COMMENT_CREATE")) limits.check("comments:" + c.userId, 30, 60000);
            if (type.equals("FRIEND_REQUEST")) limits.check("friends:" + c.userId, 20, 3600000);
            if (type.equals("REPORT_CREATE")) limits.check("reports:" + c.userId, 10, 3600000);
            if (type.startsWith("MEDIA_")) {
                mediaHandler.handleMedia(c, request);
                return;
            }
            Map<String, Object> result =
                    service.execute(c.userId, type, p, request.getIdempotencyKey());
            decoratePresence(c.userId, type, result);
            watch(c, type, result);
            c.send(WireMessage.response(request, result));
            if (type.equals("AUTH_PASSWORD_CHANGE")) {
                server.revoke(c);
                c.drainAndClose();
            }
        } catch (SocialException e) {
            SocialServer.safeSend(
                    c, WireMessage.failure(request, e.code(), e.getMessage()), e.details());
        } catch (IllegalArgumentException e) {
            SocialServer.safeSend(
                    c,
                    WireMessage.failure(request, "INVALID_REQUEST", "Dữ liệu không hợp lệ"),
                    Map.of());
        } catch (Exception e) {
            LOG.log(
                    Level.WARNING,
                    "Request failed type="
                            + request.getType()
                            + " requestId="
                            + request.getRequestId(),
                    e);
            SocialServer.safeSend(
                    c,
                    WireMessage.failure(request, "INTERNAL_ERROR", "Không thể xử lý yêu cầu"),
                    Map.of());
        }
    }

    private void decoratePresence(long actor, String type, Map<String, Object> result)
            throws Exception {
        if (type.equals("PRESENCE_GET") && result.get("items") instanceof List<?> items)
            for (Object o : items)
                if (o instanceof Map<?, ?> raw) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = (Map<String, Object>) raw;
                    m.put("online", users.containsKey(((Number) m.get("userId")).longValue()));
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
                        m.put("online", users.containsKey(target));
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

    private void watch(ClientConnection c, String type, Map<String, Object> result) {
        if (type.equals("POST_GET")) addWatch(c, result);
        else if ((type.equals("FEED_GET") || type.equals("PROFILE_POSTS_GET"))
                && result.get("items") instanceof List<?> list)
            for (Object o : list) if (o instanceof Map<?, ?> map) addWatch(c, map);
    }

    private void addWatch(ClientConnection c, Map<?, ?> p) {
        Object id = p.containsKey("postId") ? p.get("postId") : p.get("id");
        if (id instanceof Number n) {
            if (c.postWatches.size() >= 500) c.postWatches.clear();
            c.postWatches.add(n.longValue());
        }
    }
}
