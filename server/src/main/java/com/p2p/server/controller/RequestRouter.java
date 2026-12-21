package com.p2p.server.controller;

import com.p2p.common.social.WireCodec;
import com.p2p.common.social.WireMessage;
import com.p2p.server.exception.SocialException;
import com.p2p.server.network.CallSignalHandler;
import com.p2p.server.network.ClientConnection;
import com.p2p.server.network.RateLimiter;
import com.p2p.server.network.SocialServer;
import com.p2p.server.service.SocialService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Validates the wire envelope and the session before routing each TCP command. */
public final class RequestRouter {
    private final SocialServer server;
    private final SocialService service;
    private final CallSignalHandler calls;
    private final RateLimiter limits;
    private final MediaController mediaHandler;

    private final AuthController auth;
    private final FriendController friends;
    private final MessageController messages;
    private final GroupController groups;

    public RequestRouter(
            SocialServer server,
            CallSignalHandler calls,
            RateLimiter limits,
            MediaController mediaHandler) {
        this.server = server;
        this.service = server.service();

        auth = new AuthController(server, limits);
        friends = new FriendController(server, limits);
        messages = new MessageController(service, limits);
        groups = new GroupController(service);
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

    public void handle(ClientConnection c, WireMessage request) {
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
                if (c.negotiated())
                    throw new SocialException("INVALID_STATE", "Đã thương lượng phiên bản");
                if (!(p.get("supportedVersions") instanceof List<?> versions)
                        || versions.stream()
                                .noneMatch(v -> v instanceof Number n && n.intValue() == 2)) {
                    c.sendLast(
                            WireMessage.failure(
                                    request, "VERSION_UNSUPPORTED", "Không có phiên bản chung"));
                    return;
                }
                c.markNegotiated();
                c.send(WireMessage.response(request, hello()));
                return;
            }
            if (!c.negotiated()) throw new SocialException("UNAUTHENTICATED", "Cần HELLO trước");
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

                auth.authenticate(c, request);
                return;
            }
            if (c.userId() == 0) throw new SocialException("UNAUTHENTICATED", "Cần đăng nhập");
            Map<String, Object> current = service.user(c.userId());
            if (!"ACTIVE".equals(current.get("status"))
                    || ((Number) current.get("authVersion")).longValue() != c.authVersion()) {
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
                limits.check("requests:" + c.userId(), 180, 60000);
            if (type.equals("CALL_SIGNAL")) {
                c.send(WireMessage.response(request, calls.handle(c, current, p)));
                return;
            }
            if (type.equals("POST_CREATE")) limits.check("posts:" + c.userId(), 10, 60000);
            if (type.equals("COMMENT_CREATE")) limits.check("comments:" + c.userId(), 30, 60000);
            if (type.equals("REPORT_CREATE")) limits.check("reports:" + c.userId(), 10, 3600000);
            if (type.startsWith("MEDIA_")) {
                mediaHandler.handleMedia(c, request);
                return;
            }

            Map<String, Object> result = dispatch(c.userId(), type, request);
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

    private Map<String, Object> dispatch(long actor, String type, WireMessage request)
            throws Exception {
        if (FriendController.supports(type)) return friends.handle(actor, request);
        if (MessageController.supports(type)) return messages.handle(actor, request);
        if (GroupController.supports(type)) return groups.handle(actor, request);
        return service.execute(actor, type, request.getPayload(), request.getIdempotencyKey());
    }

    private void watch(ClientConnection c, String type, Map<String, Object> result) {
        if (type.equals("POST_GET")) addWatch(c, result);
        else if ((type.equals("FEED_GET") || type.equals("PROFILE_POSTS_GET"))
                && result.get("items") instanceof List<?> list)
            for (Object o : list) if (o instanceof Map<?, ?> map) addWatch(c, map);
    }

    private void addWatch(ClientConnection c, Map<?, ?> p) {
        Object id = p.containsKey("postId") ? p.get("postId") : p.get("id");
        if (id instanceof Number n) c.watchPost(n.longValue());
    }
}
