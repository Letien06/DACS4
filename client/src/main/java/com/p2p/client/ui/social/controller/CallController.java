package com.p2p.client.ui.social.controller;

import com.p2p.client.ui.social.CallWindow;
import java.awt.Window;
import java.net.InetAddress;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/** Owns the call for the current authenticated Swing session. All methods run on the EDT. */
public final class CallController {
    private enum Phase { OUTGOING, INCOMING, ACCEPTING, CONNECTED }

    private final Window owner;
    private final Function<Map<String, Object>, CompletableFuture<Map<String, Object>>> signal;
    private final Supplier<String> localName;
    private Call current;
    private CallWindow finishedWindow;

    public CallController(Window owner, Function<Map<String, Object>, CompletableFuture<Map<String, Object>>> signal,
                   Supplier<String> localName) {
        this.owner = owner;
        this.signal = signal;
        this.localName = localName;
    }

    public void start(long conversationId, long targetUserId, String displayName, boolean video) {
        if (conversationId <= 0 || targetUserId <= 0) return;
        if (current != null) {
            current.window.toFront();
            return;
        }

        Call call = open(conversationId, targetUserId, UUID.randomUUID().toString(), displayName, video, Phase.OUTGOING);
        try {
            call.window.prepareMedia(localName.get(), video);
        } catch (SocketException e) {
            finish(call, "Không thể mở cổng UDP cho cuộc gọi");
            return;
        }

        Map<String, Object> invite = call.payload("INVITE");
        invite.put("isVideo", video);
        addMedia(invite, call);
        send(invite).whenComplete((response, error) -> SwingUtilities.invokeLater(() -> {
            if (current != call || call.phase != Phase.OUTGOING) return;
            if (error != null || !delivered(response)) {
                if (error != null) send(call.payload("HANGUP"));
                finish(call, deliveryError(response));
            } else {
                call.window.ring(false);
            }
        }));
    }

    void onSignal(Map<String, Object> event) {
        if (!(event.get("action") instanceof String action)
                || !(event.get("callId") instanceof String callId) || !validId(callId)) return;
        long peer = number(event, "senderId");
        long conversation = number(event, "conversationId");
        if (peer <= 0 || conversation <= 0) return;

        if ("INVITE".equals(action)) {
            boolean video = Boolean.TRUE.equals(event.get("isVideo"));
            Endpoint endpoint = endpoint(event, video);
            if (endpoint == null) return;

            if (current != null) {
                if (!current.matches(conversation, peer, callId)) {
                    send(payload("BUSY", conversation, peer, callId));
                }
                return;
            }

            String name = event.get("callerName") instanceof String callerName ? callerName : "";
            Call call = open(conversation, peer, callId, name, video, Phase.INCOMING);
            call.remote = endpoint;
            call.window.ring(true);
            return;
        }

        Call call = current;
        if (call == null || !call.matches(conversation, peer, callId)) return;
        switch (action) {
            case "ACCEPT" -> {
                if (call.phase != Phase.OUTGOING) return;
                Endpoint endpoint = endpoint(event, call.video);
                if (endpoint == null) {
                    send(call.payload("HANGUP"));
                    finish(call, "Địa chỉ kết nối cuộc gọi không hợp lệ");
                } else {
                    call.remote = endpoint;
                    connect(call);
                }
            }
            case "BUSY", "REJECT" -> {
                if (call.phase == Phase.OUTGOING) {
                    finish(call, action.equals("BUSY") ? "Người dùng đang bận" : "Người dùng từ chối cuộc gọi");
                }
            }
            case "HANGUP" -> finish(call, switch (String.valueOf(event.get("reason"))) {
                case "TIMEOUT" -> "Cuộc gọi đã hết thời gian chờ";
                case "DISCONNECTED" -> "Đối phương đã mất kết nối";
                default -> "Đối phương đã kết thúc cuộc gọi";
            });
            default -> { }
        }
    }

    public void reset() {
        if (current != null) {
            current.timeout.stop();
            current.window.dispose();
            current = null;
        }
        closeFinishedWindow();
    }

    private Call open(long conversationId, long peer, String callId, String name, boolean video, Phase phase) {
        closeFinishedWindow();
        Call call = new Call(conversationId, peer, callId, video, phase);
        String displayName = name == null || name.isBlank() ? "Người dùng #" + peer : name;
        call.window = new CallWindow(owner, displayName, phase == Phase.OUTGOING, video,
                () -> accept(call), () -> hangup(call));
        current = call;
        call.window.setVisible(true);
        call.timeout.start();
        return call;
    }

    private void accept(Call call) {
        if (current != call || call.phase != Phase.INCOMING) return;
        call.phase = Phase.ACCEPTING;
        call.window.accepting();
        try {
            call.window.prepareMedia(localName.get(), false);
        } catch (SocketException e) {
            send(call.payload("REJECT"));
            finish(call, "Không thể mở cổng UDP cho cuộc gọi");
            return;
        }

        Map<String, Object> accept = call.payload("ACCEPT");
        addMedia(accept, call);
        send(accept).whenComplete((response, error) -> SwingUtilities.invokeLater(() -> {
            if (current != call || call.phase != Phase.ACCEPTING) return;
            if (error != null || !delivered(response)) {
                if (error != null) send(call.payload("HANGUP"));
                finish(call, deliveryError(response));
            } else {
                connect(call);
            }
        }));
    }

    private void connect(Call call) {
        try {
            call.window.connect(call.remote.host(), call.remote.audio(), call.remote.video());
            call.phase = Phase.CONNECTED;
            call.timeout.stop();
        } catch (IllegalArgumentException | IllegalStateException e) {
            send(call.payload("HANGUP"));
            finish(call, "Không thể thiết lập kết nối UDP");
        }
    }

    private void hangup(Call call) {
        if (current != call) return;
        boolean incoming = call.phase == Phase.INCOMING;
        send(call.payload(incoming ? "REJECT" : "HANGUP"));
        finish(call, incoming ? "Đã từ chối cuộc gọi" : "Cuộc gọi đã kết thúc");
    }

    private void finish(Call call, String message) {
        current = null;
        call.timeout.stop();
        closeFinishedWindow();
        finishedWindow = call.window;
        call.window.finish(message);
    }

    private void closeFinishedWindow() {
        if (finishedWindow != null) {
            finishedWindow.dispose();
            finishedWindow = null;
        }
    }

    private CompletableFuture<Map<String, Object>> send(Map<String, Object> payload) {
        try {
            return signal.apply(payload);
        } catch (RuntimeException error) {
            return CompletableFuture.failedFuture(error);
        }
    }

    private static Map<String, Object> payload(String action, long conversation, long peer, String callId) {
        return new LinkedHashMap<>(Map.of("action", action, "conversationId", conversation,
                "targetUserId", peer, "callId", callId));
    }

    private static void addMedia(Map<String, Object> payload, Call call) {
        payload.put("udpPort", call.window.audioPort());
        payload.put("videoPort", call.window.videoPort());
    }

    private static boolean delivered(Map<String, Object> response) {
        return response != null && Boolean.TRUE.equals(response.get("delivered"));
    }

    private static String deliveryError(Map<String, Object> response) {
        if (response == null) return "Không thể gửi tín hiệu cuộc gọi";
        return switch (String.valueOf(response.get("reason"))) {
            case "OFFLINE" -> "Người dùng hiện không trực tuyến";
            case "BUSY" -> "Người dùng đang bận";
            case "INACTIVE" -> "Cuộc gọi đã kết thúc hoặc hết thời gian chờ";
            case "RATE_LIMITED" -> "Đã gửi quá nhiều lời mời gọi. Vui lòng thử lại sau.";
            default -> "Không thể gửi tín hiệu cuộc gọi";
        };
    }

    private static boolean validId(String id) {
        if (id.length() != 36) return false;
        try {
            return UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    private static Endpoint endpoint(Map<String, Object> event, boolean video) {
        long audioPort = number(event, "udpPort");
        long videoPort = number(event, "videoPort");
        if (audioPort < 1 || audioPort > 65535 || (video && (videoPort < 1 || videoPort > 65535
                || audioPort == videoPort)) || !(event.get("senderHost") instanceof String host)) return null;
        if (host.length() > 64 || !(host.contains(":")
                ? host.matches("[0-9a-fA-F:.]+(%[0-9]+)?")
                : host.matches("[0-9]+(\\.[0-9]+){3}"))) return null;
        try {
            InetAddress address = InetAddress.getByName(host);
            if (address.isAnyLocalAddress() || address.isMulticastAddress()) return null;
            return new Endpoint(address, (int) audioPort, video ? (int) videoPort : 0);
        } catch (UnknownHostException error) {
            return null;
        }
    }

    private static long number(Map<String, Object> payload, String key) {
        return payload.get(key) instanceof Number number ? number.longValue() : 0;
    }

    private record Endpoint(InetAddress host, int audio, int video) {}

    private final class Call {
        private final long conversation;
        private final long peer;
        private final String id;
        private final boolean video;
        private final Timer timeout;

        private CallWindow window;
        private Phase phase;
        private Endpoint remote;

        Call(long conversation, long peer, String id, boolean video, Phase phase) {
            this.conversation = conversation;
            this.peer = peer;
            this.id = id;
            this.video = video;
            this.phase = phase;
            timeout = new Timer(50_000, event -> {
                if (current != this) return;
                send(payload("HANGUP"));
                finish(this, "Cuộc gọi đã hết thời gian chờ");
            });
            timeout.setRepeats(false);
        }

        boolean matches(long conversationId, long peerId, String callId) {
            return conversation == conversationId && peer == peerId && id.equals(callId);
        }

        Map<String, Object> payload(String action) {
            return CallController.payload(action, conversation, peer, id);
        }
    }
}
