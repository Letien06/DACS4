package com.p2p.server.social.service;

import static com.p2p.server.social.database.SqlHelper.*;
import static com.p2p.server.social.service.AccessPolicy.*;
import static com.p2p.server.social.service.RequestFields.*;

import java.sql.*;
import java.util.*;

/** Profiles, user search and online presence. */
public final class ProfileService {
    private final ServiceContext ctx;

    public ProfileService(ServiceContext ctx) {
        this.ctx = ctx;
    }

    public Map<String, Object> getProfile(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "targetUserId");
        active(c, id);
        if (blocked(c, actor, id)) throw error("NOT_FOUND");
        Map<String, Object> u = current(c, id);
        u.remove("authVersion");
        u.remove("role");
        u.remove("relationshipsVersion");
        return u;
    }

    public Map<String, Object> updateProfile(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        Map<String, Object> u = current(c, actor);
        version(u, payload);
        if (operation.equals("PROFILE_UPDATE"))
            update(
                    c,
                    "UPDATE profiles SET display_name=?,bio=?,version=version+1,updated_at=? WHERE user_id=?",
                    text(payload, "displayName", 60, false),
                    text(payload, "bio", 500, true),
                    now(),
                    actor);
        else {
            String mid = text(payload, "mediaId", 100, false);
            List<Map<String, Object>> old =
                    rows(c, "SELECT media_id FROM media_bindings WHERE avatar_user_id=?", actor);
            update(c, "DELETE FROM media_bindings WHERE avatar_user_id=?", actor);
            for (Map<String, Object> b : old)
                update(
                        c,
                        "UPDATE media SET state='RETIRED',retired_at=? WHERE id=?",
                        now(),
                        b.get("mediaId"));
            ctx.attach(c, actor, mid, "AVATAR", "avatar_user_id", actor, 0);
            update(
                    c,
                    "UPDATE profiles SET version=version+1,updated_at=? WHERE user_id=?",
                    now(),
                    actor);
        }
        ctx.event(
                c, "PROFILE_INVALIDATED", "USER", actor, lng(u, "version") + 1, publicAudience(c));
        return current(c, actor);
    }

    public Map<String, Object> searchUsers(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        String q = text(payload, "query", 60, false);
        if (q.length() < 2) throw error("INVALID_REQUEST");
        String pattern = "%" + q.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        return ctx.page(
                c,
                actor,
                operation + q,
                payload,
                "SELECT u.id,u.username,p.display_name FROM users u JOIN profiles p ON p.user_id=u.id WHERE u.status='ACTIVE' AND(u.username LIKE ? ESCAPE '!' OR p.display_name LIKE ? ESCAPE '!') AND NOT EXISTS(SELECT 1 FROM blocks b WHERE(b.blocker_id=? AND b.blocked_id=u.id) OR(b.blocked_id=? AND b.blocker_id=u.id)) AND u.id<? ORDER BY u.id DESC",
                List.of(pattern, pattern, actor, actor));
    }

    public Map<String, Object> getPresence(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        Object ids = payload.get("userIds");
        if (!(ids instanceof List<?> list) || list.size() > 50) throw error("INVALID_REQUEST");
        List<Map<String, Object>> items = new ArrayList<>();
        for (Object id : list) {
            if (!(id instanceof Number n)) throw error("INVALID_REQUEST");
            if (n.longValue() == actor || friends(c, actor, n.longValue()))
                items.add(
                        map(
                                "userId",
                                n.longValue(),
                                "online",
                                ctx.presence.test(n.longValue()),
                                "asOf",
                                now()));
        }
        return map("items", items);
    }
}
