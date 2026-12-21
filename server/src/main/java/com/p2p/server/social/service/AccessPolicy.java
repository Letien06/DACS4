package com.p2p.server.social.service;

import static com.p2p.server.social.database.SqlHelper.*;
import static com.p2p.server.social.service.RequestFields.*;

import java.sql.*;
import java.util.*;

/** Shared user and conversation checks on the caller’s JDBC connection. */
public final class AccessPolicy {
    private AccessPolicy() {}

    public static Map<String, Object> current(Connection c, long actor) throws Exception {
        return one(
                c,
                "SELECT u.id,u.username,p.display_name,p.bio,p.version,u.role,u.status,u.auth_version,u.relationships_version,(SELECT media_id FROM media_bindings WHERE avatar_user_id=u.id) AS avatar_media_id FROM users u JOIN profiles p ON p.user_id=u.id WHERE u.id=?",
                actor);
    }

    public static void active(Connection c, long actor) throws Exception {
        Map<String, Object> u = current(c, actor);
        if (!"ACTIVE".equals(u.get("status"))) throw error("ACCOUNT_SUSPENDED");
    }

    public static boolean blocked(Connection c, long a, long b) throws Exception {
        return !rows(
                        c,
                        "SELECT 1 FROM blocks WHERE (blocker_id=? AND blocked_id=?) OR(blocker_id=? AND blocked_id=?)",
                        a,
                        b,
                        b,
                        a)
                .isEmpty();
    }

    public static boolean friends(Connection c, long a, long b) throws Exception {
        return !blocked(c, a, b)
                && !rows(
                                c,
                                "SELECT 1 FROM relationships WHERE low_user_id=? AND high_user_id=? AND status='ACCEPTED'",
                                Math.min(a, b),
                                Math.max(a, b))
                        .isEmpty();
    }

    public static void friendship(Connection c, long a, long b) throws Exception {
        if (a == b) throw error("INVALID_REQUEST");
        active(c, b);
        if (!friends(c, a, b)) throw error("FRIENDSHIP_REQUIRED");
    }

    public static Map<String, Object> member(Connection c, long a, long id) throws Exception {
        return one(
                c,
                "SELECT m.*,v.kind,v.status,v.last_seq,v.version,v.owner_id FROM conversation_members m JOIN conversations v ON v.id=m.conversation_id WHERE m.user_id=? AND m.conversation_id=? AND m.left_at IS NULL AND v.status='ACTIVE'",
                a,
                id);
    }

    public static void sendPolicy(Connection c, long a, long id) throws Exception {
        Map<String, Object> m = member(c, a, id);
        if ("DIRECT".equals(m.get("kind"))) {
            Map<String, Object> other =
                    one(
                            c,
                            "SELECT user_id FROM conversation_members WHERE conversation_id=? AND user_id<>?",
                            id,
                            a);
            friendship(c, a, lng(other, "userId"));
        } else if (lng(
                        one(
                                c,
                                "SELECT count(*) n FROM conversation_members m JOIN users u ON u.id=m.user_id WHERE m.conversation_id=? AND m.left_at IS NULL AND u.status='ACTIVE'",
                                id),
                        "n")
                < 2) throw error("INVALID_STATE");
    }

    public static List<Long> recipients(Connection c, long id) throws Exception {
        return rows(
                        c,
                        "SELECT user_id FROM conversation_members WHERE conversation_id=? AND left_at IS NULL",
                        id)
                .stream()
                .map(r -> lng(r, "userId"))
                .toList();
    }

    public static void join(Connection c, long group, long user, String role, long seq)
            throws Exception {
        update(
                c,
                "INSERT INTO conversation_members(conversation_id,user_id,role,joined_at,visible_from_seq,last_delivered_seq,last_read_seq) VALUES(?,?,?,?,?,?,?)",
                group,
                user,
                role,
                now(),
                seq,
                seq - 1,
                seq - 1);
    }

    public static List<Long> publicAudience(Connection c) throws Exception {
        return rows(c, "SELECT id FROM users WHERE status='ACTIVE'").stream()
                .map(r -> lng(r, "id"))
                .toList();
    }
}
