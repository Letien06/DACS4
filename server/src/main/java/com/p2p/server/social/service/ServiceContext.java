package com.p2p.server.social.service;

import static com.p2p.server.social.database.SqlHelper.*;
import static com.p2p.server.social.service.RequestFields.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.*;
import com.p2p.server.social.ImageModerationService;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.*;
import java.util.*;

/** Per-server configuration and helpers shared by commands in the same transaction. */
public final class ServiceContext {
    final ObjectMapper json =
            new ObjectMapper()
                    .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                    .configure(DeserializationFeature.USE_LONG_FOR_INTS, true);
    private final byte[] cursorSecret = new byte[32];
    volatile java.util.function.LongPredicate presence = id -> false;
    volatile boolean imageModerationRequired;

    public void requireImageModeration() {
        imageModerationRequired = true;
    }

    public void setPresenceProvider(java.util.function.LongPredicate provider) {
        presence = Objects.requireNonNull(provider);
    }

    public ServiceContext() {
        new SecureRandom().nextBytes(cursorSecret);
    }

    public ObjectMapper mapper() {
        return json;
    }

    public String hash(Object p) throws Exception {
        return HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(p)));
    }

    void attach(
            Connection c,
            long actor,
            String media,
            String purpose,
            String column,
            long target,
            int slot)
            throws Exception {
        Map<String, Object> m = one(c, "SELECT * FROM media WHERE id=?", media);
        if (lng(m, "ownerId") != actor
                || !purpose.equals(m.get("purpose"))
                || !"READY".equals(m.get("state"))
                || lng(m, "expiresAt") < now()) throw error("INVALID_STATE");
        if (lng(m, "declaredSize") > (purpose.equals("CHAT_FILE") ? 25L : 5L) * 1024 * 1024)
            throw error("FILE_TOO_LARGE");
        if (imageModerationRequired)
            ImageModerationService.requireSendable(
                    c, media, String.valueOf(m.get("mimeType")).startsWith("image/"));
        update(
                c,
                "INSERT INTO media_bindings(media_id," + column + ",slot,bound_at) VALUES(?,?,?,?)",
                media,
                target,
                slot,
                now());
        update(c, "UPDATE media SET state='ATTACHED' WHERE id=?", media);
    }

    void event(
            Connection c,
            String type,
            String aggregate,
            long id,
            long revision,
            List<Long> audience)
            throws Exception {
        update(
                c,
                "INSERT INTO outbox_events(event_id,type,aggregate_type,aggregate_id,aggregate_version,audience_json,created_at) VALUES(?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(),
                type,
                aggregate,
                id,
                revision,
                json.writeValueAsString(audience),
                now());
    }

    void notifyUser(
            Connection c,
            long recipient,
            long actor,
            String type,
            String key,
            String column,
            long id,
            long seq)
            throws Exception {
        if (recipient == actor) return;
        String conflict =
                c.getMetaData().getDatabaseProductName().equals("MySQL")
                        ? " AS incoming ON DUPLICATE KEY UPDATE latest_seq=incoming.latest_seq, updated_at=incoming.updated_at,"
                                + " is_read=CASE WHEN incoming.type='MESSAGE' THEN 0 ELSE notifications.is_read END"
                        : " ON CONFLICT(recipient_id,source_key) DO UPDATE SET latest_seq=excluded.latest_seq,"
                                + " updated_at=excluded.updated_at,is_read=CASE WHEN excluded.type='MESSAGE' THEN 0 ELSE notifications.is_read END";
        update(
                c,
                "INSERT INTO notifications(recipient_id,actor_id,type,source_key,"
                        + column
                        + ",latest_seq,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)"
                        + conflict,
                recipient,
                actor,
                type,
                key,
                id,
                seq,
                now(),
                now());
        event(c, "NOTIFICATION_CHANGED", "NOTIFICATION", id, seq, List.of(recipient));
    }

    String cursor(long actor, String scope, long anchor) throws Exception {
        String body = actor + "|" + hash(scope) + "|" + anchor;
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(cursorSecret, "HmacSHA256"));
        String signature =
                HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString((body + "|" + signature).getBytes(StandardCharsets.UTF_8));
    }

    long anchor(long actor, String scope, Object cursor) throws Exception {
        if (cursor == null) return Long.MAX_VALUE;
        try {
            String decoded =
                    new String(
                            Base64.getUrlDecoder().decode((String) cursor), StandardCharsets.UTF_8);
            String[] bits = decoded.split("\\|");
            long n = Long.parseLong(bits[2]);
            if (!cursor(actor, scope, n).equals(cursor)) throw error("INVALID_REQUEST");
            return n;
        } catch (Exception e) {
            throw error("INVALID_REQUEST");
        }
    }

    int limit(Map<String, Object> p, int max) throws Exception {
        long n = p.containsKey("limit") ? number(p, "limit") : 20;
        if (n < 1 || n > max) throw error("INVALID_REQUEST");
        return (int) n;
    }

    Map<String, Object> page(
            Connection c,
            long actor,
            String scope,
            Map<String, Object> p,
            String sql,
            List<?> params)
            throws Exception {
        int limit = limit(p, 50);
        List<Object> args = new ArrayList<>(params);
        args.add(anchor(actor, scope, p.get("cursor")));
        args.add(limit + 1);
        List<Map<String, Object>> list = rows(c, sql + " LIMIT ?", args.toArray());
        boolean more = list.size() > limit;
        if (more) list.remove(list.size() - 1);
        return map(
                "items",
                list,
                "nextCursor",
                more ? cursor(actor, scope, lng(list.get(list.size() - 1), "id")) : null,
                "hasMore",
                more);
    }

    Map<String, Object> orderedPage(
            Connection c,
            long actor,
            String scope,
            Map<String, Object> p,
            String sql,
            String timeColumn,
            String timeKey,
            String idColumn,
            List<?> params)
            throws Exception {
        long time = Long.MAX_VALUE, id = Long.MAX_VALUE;
        Object raw = p.get("cursor");
        if (raw != null) {
            try {
                Map<String, Object> decoded =
                        json.readValue(
                                Base64.getUrlDecoder().decode((String) raw),
                                new TypeReference<Map<String, Object>>() {});
                time = lng(decoded, "time");
                id = lng(decoded, "id");
                if (!cursor(actor, scope + ":" + time, id).equals(decoded.get("signature")))
                    throw error("INVALID_REQUEST");
            } catch (Exception e) {
                throw error("INVALID_REQUEST");
            }
        }
        int count = limit(p, 50);
        List<Object> args = new ArrayList<>(params);
        args.add(time);
        args.add(time);
        args.add(id);
        args.add(count + 1);
        List<Map<String, Object>> list =
                rows(
                        c,
                        sql
                                + " AND ("
                                + timeColumn
                                + "<? OR("
                                + timeColumn
                                + "=? AND "
                                + idColumn
                                + "<?)) ORDER BY "
                                + timeColumn
                                + " DESC,"
                                + idColumn
                                + " DESC LIMIT ?",
                        args.toArray());
        boolean more = list.size() > count;
        if (more) list.remove(list.size() - 1);
        String next = null;
        if (more) {
            Map<String, Object> last = list.get(list.size() - 1);
            long timestamp = lng(last, timeKey), lastId = lng(last, "id");
            next =
                    Base64.getUrlEncoder()
                            .withoutPadding()
                            .encodeToString(
                                    json.writeValueAsBytes(
                                            map(
                                                    "time",
                                                    timestamp,
                                                    "id",
                                                    lastId,
                                                    "signature",
                                                    cursor(
                                                            actor,
                                                            scope + ":" + timestamp,
                                                            lastId))));
        }
        return map("items", list, "nextCursor", next, "hasMore", more);
    }
}
