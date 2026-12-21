package com.p2p.server.social.service;

import static com.p2p.server.social.database.SqlHelper.*;
import static com.p2p.server.social.service.AccessPolicy.*;
import static com.p2p.server.social.service.RequestFields.*;

import java.sql.*;
import java.util.*;

/** Friend requests, relationship transitions and blocking. */
public final class FriendService {
    private final ServiceContext ctx;

    public FriendService(ServiceContext ctx) {
        this.ctx = ctx;
    }

    public Map<String, Object> sendFriendRequest(
            Connection c, long actor, Map<String, Object> payload) throws Exception {
        long otherUserId = number(payload, "targetUserId");
        if (actor == otherUserId) throw error("INVALID_REQUEST");
        active(c, otherUserId);
        if (blocked(c, actor, otherUserId)) throw error("ACTION_FORBIDDEN");
        List<Map<String, Object>> old =
                rows(
                        c,
                        "SELECT * FROM relationships WHERE low_user_id=? AND high_user_id=? AND status IN('PENDING','ACCEPTED')",
                        Math.min(actor, otherUserId),
                        Math.max(actor, otherUserId));
        if (!old.isEmpty()) {
            Map<String, Object> r = old.get(0);
            if (r.get("status").equals("ACCEPTED")) throw error("ALREADY_FRIENDS");
            if (lng(r, "requesterId") != actor) throw error("INCOMING_REQUEST_EXISTS");
            return relation(r);
        }
        long id =
                insert(
                        c,
                        "INSERT INTO relationships(low_user_id,high_user_id,requester_id,addressee_id,status,requested_at) VALUES(?,?,?,?,'PENDING',?)",
                        Math.min(actor, otherUserId),
                        Math.max(actor, otherUserId),
                        actor,
                        otherUserId,
                        now());
        relationsChanged(c, actor, otherUserId, id, 1);
        ctx.notifyUser(
                c, otherUserId, actor, "FRIEND_REQUEST", "request:" + id, "relation_id", id, 0);
        return relation(one(c, "SELECT * FROM relationships WHERE id=?", id));
    }

    public Map<String, Object> changeFriendship(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "relationId");
        Map<String, Object> r = one(c, "SELECT * FROM relationships WHERE id=?", id);
        long sender = lng(r, "requesterId"), receiver = lng(r, "addresseeId");
        if (actor != sender && actor != receiver) throw error("NOT_FOUND");
        String status = (String) r.get("status");
        if (operation.equals("FRIEND_REMOVE")) {
            if (!status.equals("ACCEPTED")) throw error("INVALID_STATE");
        } else {
            version(r, payload);
            if (!status.equals("PENDING")) throw error("INVALID_STATE");
            if (actor != (operation.equals("FRIEND_CANCEL") ? sender : receiver))
                throw error("ACTION_FORBIDDEN");
        }
        if (operation.equals("FRIEND_ACCEPT")) {
            active(c, sender);
            active(c, receiver);
            if (blocked(c, sender, receiver)) throw error("ACTION_FORBIDDEN");
        }
        String next =
                switch (operation) {
                    case "FRIEND_ACCEPT" -> "ACCEPTED";
                    case "FRIEND_REJECT" -> "REJECTED";
                    case "FRIEND_CANCEL" -> "CANCELLED";
                    default -> "REMOVED";
                };
        update(
                c,
                "UPDATE relationships SET status=?,version=version+1,resolved_at=? WHERE id=?",
                next,
                now(),
                id);
        relationsChanged(c, sender, receiver, id, lng(r, "version") + 1);
        if (next.equals("ACCEPTED"))
            ctx.notifyUser(c, sender, actor, "FRIEND_ACCEPT", "accept:" + id, "relation_id", id, 0);
        return relation(one(c, "SELECT * FROM relationships WHERE id=?", id));
    }

    public Map<String, Object> listRelations(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        String kind = text(payload, "kind", 20, false);
        String predicate =
                switch (kind) {
                    case "INCOMING" -> "addressee_id=? AND status='PENDING'";
                    case "OUTGOING" -> "requester_id=? AND status='PENDING'";
                    case "FRIENDS" -> "(low_user_id=? OR high_user_id=?) AND status='ACCEPTED'";
                    default -> throw error("INVALID_REQUEST");
                };
        Map<String, Object> result =
                ctx.page(
                        c,
                        actor,
                        operation + kind,
                        payload,
                        "SELECT * FROM relationships WHERE "
                                + predicate
                                + " AND id<? ORDER BY id DESC",
                        kind.equals("FRIENDS") ? List.of(actor, actor) : List.of(actor));
        for (Object raw : (List<?>) result.get("items")) {
            Map<String, Object> relation = (Map<String, Object>) raw;
            long other =
                    lng(relation, "lowUserId") == actor
                            ? lng(relation, "highUserId")
                            : lng(relation, "lowUserId");
            Map<String, Object> u = current(c, other);
            relation.put("userId", other);
            relation.put("displayName", u.get("displayName"));
            relation.put("username", u.get("username"));
            relation.put("avatarMediaId", u.get("avatarMediaId"));
            relation.put("relationId", relation.get("id"));
            if (kind.equals("FRIENDS")) {
                relation.put("online", ctx.presence.test(other));
                relation.put("asOf", now());
            }
        }
        return result;
    }

    public Map<String, Object> setBlocked(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long otherUserId = number(payload, "targetUserId");
        if (actor == otherUserId) throw error("INVALID_REQUEST");
        one(c, "SELECT id FROM users WHERE id=?", otherUserId);
        boolean value = bool(payload, "blocked");
        if (value) {
            if (rows(
                            c,
                            "SELECT 1 FROM blocks WHERE blocker_id=? AND blocked_id=?",
                            actor,
                            otherUserId)
                    .isEmpty())
                update(c, "INSERT INTO blocks VALUES(?,?,?)", actor, otherUserId, now());
            update(
                    c,
                    "UPDATE relationships SET status=CASE status WHEN 'PENDING' THEN 'CANCELLED' ELSE 'REMOVED' END,version=version+1,resolved_at=? WHERE low_user_id=? AND high_user_id=? AND status IN('PENDING','ACCEPTED')",
                    now(),
                    Math.min(actor, otherUserId),
                    Math.max(actor, otherUserId));
        } else
            update(c, "DELETE FROM blocks WHERE blocker_id=? AND blocked_id=?", actor, otherUserId);
        relationsChanged(c, actor, otherUserId, 0, 1);
        return map("targetUserId", otherUserId, "blocked", value);
    }

    public Map<String, Object> listBlocked(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        return ctx.page(
                c,
                actor,
                operation,
                payload,
                "SELECT u.id,u.username,p.display_name FROM blocks b JOIN users u ON u.id=b.blocked_id JOIN profiles p ON p.user_id=u.id WHERE b.blocker_id=? AND u.id<? ORDER BY u.id DESC",
                List.of(actor));
    }

    Map<String, Object> relation(Map<String, Object> r) {
        r.put("relationId", r.get("id"));
        return r;
    }

    void relationsChanged(Connection c, long actor, long otherUserId, long id, long version)
            throws Exception {
        update(
                c,
                "UPDATE users SET relationships_version=relationships_version+1 WHERE id IN(?,?)",
                actor,
                otherUserId);
        ctx.event(c, "RELATION_CHANGED", "RELATION", id, version, List.of(actor, otherUserId));
    }
}
