package com.p2p.client.ui.social.model;

import com.p2p.client.network.social.SocialClient;
import java.util.LinkedHashMap;
import java.util.Map;

/** Current account and connection. The reconnect token invalidates work from older sessions. */
public final class SessionState {
    private volatile SocialClient client;
    private volatile long reconnectToken;

    private Map<String, Object> currentUser = new LinkedHashMap<>();

    private String host = "127.0.0.1";
    private int port = Integer.getInteger("social.port", 5000);

    private boolean authenticated;

    public SocialClient client() { return client; }
    public void setClient(SocialClient connection) { client = connection; }

    public long reconnectToken() { return reconnectToken; }
    public long invalidateReconnect() { return ++reconnectToken; }

    public Map<String, Object> currentUser() { return java.util.Collections.unmodifiableMap(currentUser); }
    public void setCurrentUser(Map<String, Object> user) { currentUser = new LinkedHashMap<>(user); }
    public void updateProfile(Map<String, Object> profile) { currentUser.putAll(profile); }
    public void clearUser() { currentUser.clear(); }

    public String host() { return host; }
    public void setHost(String host) { this.host = host; }
    public int port() { return port; }
    public void setPort(int port) { this.port = port; }

    public boolean authenticated() { return authenticated; }
    public void setAuthenticated(boolean value) { authenticated = value; }
}
