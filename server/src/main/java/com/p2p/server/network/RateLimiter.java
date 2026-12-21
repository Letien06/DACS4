package com.p2p.server.network;

import com.p2p.server.exception.SocialException;

import java.util.*;

/** Per-server counters, shared between connection and call commands. */
public final class RateLimiter {
    final Map<String, Window> windows = new HashMap<>();

    public synchronized void check(String key, int cap, long period) throws SocialException {
        long now = System.currentTimeMillis();
        if (windows.size() > 10000)
            windows.entrySet().removeIf(e -> now - e.getValue().start > 3600000);
        Window w = windows.get(key);
        if (w == null || now - w.start >= period) {
            w = new Window(now);
            windows.put(key, w);
        }
        if (++w.count > cap)
            throw new SocialException(
                    "RATE_LIMITED",
                    "Bạn thao tác quá nhanh",
                    Map.of("retryAfterMs", Math.max(1, period - (now - w.start))));
    }

    static final class Window {
        final long start;
        int count;

        Window(long s) {
            start = s;
        }
    }
}
