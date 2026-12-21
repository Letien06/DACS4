package com.p2p.client.ui.social.controller;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.service.RequestService;
import com.p2p.client.network.social.SocialClient;
import com.p2p.client.network.social.UdpClient;
import com.p2p.client.ui.AppIcon;
import com.p2p.client.ui.Theme;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import javax.swing.JButton;
import static com.p2p.client.ui.social.Values.bool;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.of;

/** Authenticates, binds TCP and UDP listeners, reconnects and clears account resources. */
public final class SessionController {
    private final SocialWindow app;

    public SessionController(SocialWindow app) {
        this.app = app;
    }

    private long udpExpiresAt;
    private final javax.swing.Timer udpRefresh = new javax.swing.Timer(60000, e -> refreshUdp());
    private UdpClient udp;

    public void prepareAuth() {
        app.calls().reset();
        app.session().invalidateReconnect();
        app.session().setAuthenticated(false);
        app.invalidateView();
        app.chat().leaveConversation();
        app.session().clearUser();
        app.conversations().resetConversationRail();
        app.thumbnails().bind(null);
        app.events().stopCountRefresh();
        app.conversations().stopRefresh();
        udpRefresh.stop();
        for (Window window : app.getOwnedWindows()) window.dispose();
    }

    public void authenticate(boolean register, String username, String name, char[] secret,
                      String serverHost, int serverPort, Consumer<Throwable> finished) {
        app.session().invalidateReconnect();

        CompletableFuture.supplyAsync(() -> {
            SocialClient c = null;
            try {
                if (app.session().client() != null) app.session().client().close();
                c = new SocialClient(serverHost, serverPort);
                c.connect().join();
                Map<String, Object> login = c.request(register ? "AUTH_REGISTER" : "AUTH_LOGIN",
                        of("username", username, "password", new String(secret), "displayName", register ? name : null)).join();
                app.session().setClient(c);
                return login;
            } catch (Throwable ex) {
                if (c != null) c.close();
                throw new CompletionException(ex);
            } finally {
                Arrays.fill(secret, '\0');
            }
        }, app.workers()).whenComplete((login, error) -> RequestService.invoke(() -> {
            app.session().setHost(serverHost);
            app.session().setPort(serverPort);
            finished.accept(error);
            if (error != null) return;
            if (register) {
                app.ui().info("Tạo tài khoản thành công! Bạn có thể đăng nhập ngay bây giờ.");
                app.session().client().close();
                app.session().setClient(null);
                app.auth().showAuth(false);
                return;
            }
            startSession(login);
        }));
    }

    private void startSession(Map<String, Object> login) {
        app.session().setCurrentUser(map(login.get("currentUser")));
        if (app.session().currentUser().isEmpty()) app.session().setCurrentUser(map(login.get("user")));
        if (app.chat().pendingOwnerId() != 0 && app.chat().pendingOwnerId() != id(app.session().currentUser(), "user")) {
            app.chat().clearPending();
            app.resetMedia();
        }
        app.chat().setPendingOwnerId(id(app.session().currentUser(), "user"));
        app.media().bind(app.session().client());
        app.thumbnails().bind(app.session().client());
        app.session().setAuthenticated(true);
        SocialClient logged = app.session().client();
        logged.onEvent(event -> {
            app.media().event(event);
            RequestService.invoke(() -> { if (app.session().client() == logged) app.events().onEvent(event); });
        });
        logged.onDisconnect(errorCause -> RequestService.invoke(() -> {
            if (app.session().client() == logged && app.session().authenticated()) disconnected(errorCause);
        }));
        setupUdp(login);
        app.shell().showMain();
        app.requests().query("STATE_SYNC", of("limit", 20), r -> app.events().refreshCount());
        app.conversations().showConversations();
    }

    private void setupUdp(Map<String, Object> login) {
        if (udp != null) udp.close();
        Map<String, Object> config = map(login.get("udp"));
        if (config.isEmpty()) config = new LinkedHashMap<>(login);
        if (!config.containsKey("sessionId")) config.put("sessionId", login.get("sessionId"));
        udpExpiresAt = num(config, "keyExpiresAt");
        SocialClient expected = app.session().client();
        Map<String, Object> finalConfig = config;
        app.workers().execute(() -> {
            try {
                UdpClient created = new UdpClient(app.session().host(), (int) (num(finalConfig, "serverUdpPort") == 0 ? 5002 : num(finalConfig, "serverUdpPort")));
                created.onTyping(p -> RequestService.invoke(() -> {
                    if (!app.session().authenticated() || app.session().client() != expected || udp != created) return;
                    if (app.chat().activeConversation() == num(p, "conversationId")) {
                        app.chatView().showTyping(bool(p, "typing"), num(p, "expiresAt") - expected.serverTime());
                    }
                }));
                created.configure(finalConfig, expected.serverTime());
                RequestService.invoke(() -> {
                    if (app.session().client() == expected && app.session().authenticated()) {
                        udp = created;
                        udpRefresh.start();
                    } else created.close();
                });
            } catch (Exception ignored) {
                /* UDP loss never prevents reliable TCP chat. */
            }
        });
    }

    private void refreshUdp() {
        if (!app.session().authenticated() || udp == null || app.session().client() == null || app.session().client().serverTime() < udpExpiresAt - 120000) return;
        app.requests().query("UDP_SESSION_REFRESH", of(), p -> setupUdp(p));
    }

    public void logout() {
        if (!app.ui().confirm("Bạn có chắc chắn muốn đăng xuất khỏi SafeChat?")) return;
        app.requests().query("AUTH_LOGOUT", of(), r -> {
            clearSession();
            app.auth().showAuth(false);
        });
    }

    public void clearSession() {
        app.calls().reset();
        app.session().invalidateReconnect();
        app.session().setAuthenticated(false);
        app.conversations().resetConversationRail();
        app.thumbnails().bind(null);
        udpRefresh.stop();
        for (Window window : app.getOwnedWindows()) window.dispose();
        if (udp != null) { udp.close(); udp = null; }
        if (app.session().client() != null) { app.session().client().close(); app.session().setClient(null); }
        app.resetMedia();
        app.chat().clearMessages();
        app.chat().clearPending();
        app.chat().setPendingOwnerId(0);
        app.session().clearUser();
        app.body().removeAll();
    }

    public void disconnected(Throwable error) {
        app.calls().reset();
        app.session().setAuthenticated(false);
        app.shell().connection().setText("Mất kết nối · Đang thử kết nối lại...");
        app.shell().connection().setForeground(Theme.WARNING);
        app.shell().connection().setIcon(new AppIcon(AppIcon.Type.DOT, Theme.WARNING, 10));
        if (udp != null) udp.close();
        udpRefresh.stop();
        app.media().disconnected();
        app.chatView().disableComposer();
        app.events().stopCountRefresh();
        disableButtons(app.body());
        long token = app.session().invalidateReconnect();
        if (error == null) return;
        app.workers().execute(() -> {
            for (int attempt = 0; attempt < 6 && app.session().reconnectToken() == token; attempt++) {
                try {
                    Thread.sleep(Math.min(30000, 1000L << attempt) + ThreadLocalRandom.current().nextInt(250));
                    if (app.session().reconnectToken() != token) return;
                    SocialClient candidate = new SocialClient(app.session().host(), app.session().port());
                    try {
                        candidate.connect().join();
                        if (app.session().reconnectToken() != token) { candidate.close(); return; }
                        app.session().setClient(candidate);
                        RequestService.invoke(() -> {
                            if (app.session().reconnectToken() == token) {
                                app.auth().showAuth(false);
                                app.ui().info("Đã kết nối lại thành công. Vui lòng đăng nhập lại.");
                            }
                        });
                        return;
                    } catch (Throwable e) {
                        candidate.close();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            RequestService.invoke(() -> {
                if (app.session().reconnectToken() == token) {
                    app.shell().connection().setText("Mất kết nối · Bấm Đăng nhập lại");
                    app.shell().connection().setForeground(Theme.DANGER);
                    app.shell().connection().setIcon(new AppIcon(AppIcon.Type.DOT, Theme.DANGER, 10));
                }
            });
        });
    }

    public void disableButtons(Container c) {
        for (Component child : c.getComponents()) {
            if (child instanceof JButton b) b.setEnabled(false);
            if (child instanceof Container nested) disableButtons(nested);
        }
    }

    public void sendTyping(long conversationId, boolean typing) {
        if (udp != null) udp.typing(conversationId, typing);
    }

    public void closeUdp() {
        udpRefresh.stop();
        if (udp != null) udp.close();
    }
}
