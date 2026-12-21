package com.p2p.server.social.service;

import static com.p2p.server.social.database.SqlHelper.lng;

import com.p2p.server.social.SocialException;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Read and validate fields from SafeChat wire requests. */
public final class RequestFields {
    private RequestFields() {}

    public static SocialException error(String code) {
        return new SocialException(code, code.replace('_', ' '));
    }

    public static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2)
            m.put((String) kv[i], kv[i + 1] instanceof Integer n ? n.longValue() : kv[i + 1]);
        return m;
    }

    public static long number(Map<String, Object> p, String k) throws SocialException {
        Object v = p.get(k);
        if (!(v instanceof Number n) || n.longValue() < 0 || n.doubleValue() != n.longValue())
            throw error("INVALID_REQUEST");
        return n.longValue();
    }

    public static String text(Map<String, Object> p, String k, int max, boolean empty)
            throws SocialException {
        Object v = p.get(k);
        if (!(v instanceof String s)) throw error("INVALID_REQUEST");
        s = s.trim();
        if (s.length() > max
                || (!empty && s.isEmpty())
                || s.codePoints()
                        .anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t'))
            throw error("INVALID_REQUEST");
        return s;
    }

    public static boolean bool(Map<String, Object> p, String k) throws SocialException {
        if (!(p.get(k) instanceof Boolean b)) throw error("INVALID_REQUEST");
        return b;
    }

    public static String password(Map<String, Object> p, String key) throws SocialException {
        Object v = p.get(key);
        if (!(v instanceof String s)
                || s.length() < 10
                || s.length() > 128
                || s.getBytes(StandardCharsets.UTF_8).length > 512) throw error("INVALID_REQUEST");
        return s;
    }

    public static void fields(Map<String, Object> p, String allowed) throws SocialException {
        Set<String> keys = new HashSet<>(Arrays.asList(allowed.split(",")));
        if (!keys.containsAll(p.keySet())) throw error("INVALID_REQUEST");
    }

    public static long now() {
        return System.currentTimeMillis();
    }

    public static void version(Map<String, Object> resource, Map<String, Object> p)
            throws Exception {
        if (lng(resource, "version") != number(p, "expectedVersion"))
            throw new SocialException(
                    "VERSION_CONFLICT",
                    "Resource changed",
                    map("currentVersion", resource.get("version")));
    }
}
