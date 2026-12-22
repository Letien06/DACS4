package com.p2p.server.service;

import static com.p2p.server.database.SqlHelper.*;
import static com.p2p.server.service.AccessPolicy.*;
import static com.p2p.server.service.RequestFields.*;

import com.p2p.server.repository.FriendRepository;
import com.p2p.server.repository.UserRepository;

import java.sql.*;
import java.util.*;

/** Friend requests, relationship transitions and blocking. */
public final class FriendService {
    private final ServiceContext ctx;

    public FriendService(ServiceContext ctx) {
        this.ctx = ctx;
    }

    public Map<String, Object> sendFriendRequest(
            Connection c,
            long actor,
            Map<String, Object> payload) throws Exception {
        long otherUserId = number(payload, "targetUserId");

        if (actor == otherUserId) {
            throw error("INVALID_REQUEST");
        }

        active(c, otherUserId);

        if (blocked(c, actor, otherUserId)) {
            throw error("ACTION_FORBIDDEN");
        }

        List<Map<String, Object>> old = FriendRepository.findActive(
                c,
                Math.min(actor, otherUserId),
                Math.max(actor, otherUserId));

        if (!old.isEmpty()) {
            Map<String, Object> r = old.get(0);

            if (r.get("status").equals("ACCEPTED")) {
                throw error("ALREADY_FRIENDS");
            }

            if (lng(r, "requesterId") != actor) {
                throw error("INCOMING_REQUEST_EXISTS");
            }

            return relation(r);
        }

        long id = FriendRepository.createPending(c, actor, otherUserId, now());
        relationsChanged(c, actor, otherUserId, id, 1);

        ctx.notifyUser(
                c,
                otherUserId,
                actor,
                "FRIEND_REQUEST",
                "request:" + id,
                "relation_id",
                id,
                0);

        return relation(FriendRepository.getById(c, id));
    }

    public Map<String, Object> changeFriendship(
            Connection c,
            long actor,
            String operation,
            Map<String, Object> payload) throws Exception {
        long id = number(payload, "relationId");
        Map<String, Object> r = FriendRepository.getById(c, id);

        long sender = lng(r, "requesterId");
        long receiver = lng(r, "addresseeId");

        if (actor != sender && actor != receiver) {
            throw error("NOT_FOUND");
        }

        String status = (String) r.get("status");
        if (operation.equals("FRIEND_REMOVE")) {
            if (!status.equals("ACCEPTED")) {
                throw error("INVALID_STATE");
            }
        } else {
            version(r, payload);

            if (!status.equals("PENDING")) {
                throw error("INVALID_STATE");
            }

            if (actor != (operation.equals("FRIEND_CANCEL") ? sender : receiver)) {
                throw error("ACTION_FORBIDDEN");
            }
        }

        if (operation.equals("FRIEND_ACCEPT")) {
            active(c, sender);
            active(c, receiver);
            if (blocked(c, sender, receiver)) {
                throw error("ACTION_FORBIDDEN");
            }
        }

        String next = switch (operation) {
            case "FRIEND_ACCEPT" -> "ACCEPTED";
            case "FRIEND_REJECT" -> "REJECTED";
            case "FRIEND_CANCEL" -> "CANCELLED";
            default -> "REMOVED";
        };

        FriendRepository.resolve(c, next, now(), id);
        relationsChanged(c, sender, receiver, id, lng(r, "version") + 1);

        if (next.equals("ACCEPTED")) {
            ctx.notifyUser(
                    c,
                    sender,
                    actor,
                    "FRIEND_ACCEPT",
                    "accept:" + id,
                    "relation_id",
                    id,
                    0);
        }

        return relation(FriendRepository.getById(c, id));
    }

    public Map<String, Object> listRelations(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        String kind = text(payload, "kind", 20, false);

        Map<String, Object> result = ctx.page(
                c,
                actor,
                operation + kind,
                payload,
                FriendRepository.relationsSql(kind),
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

        if (actor == otherUserId) {
            throw error("INVALID_REQUEST");
        }

        UserRepository.requireExists(c, otherUserId);
        boolean value = bool(payload, "blocked");

        if (value) {
            if (FriendRepository.findBlock(c, actor, otherUserId).isEmpty()) {
                FriendRepository.block(c, actor, otherUserId, now());
            }

            FriendRepository.revokeBetween(
                    c, now(), Math.min(actor, otherUserId), Math.max(actor, otherUserId));
        } else {
            FriendRepository.unblock(c, actor, otherUserId);
        }

        relationsChanged(c, actor, otherUserId, 0, 1);

        return map("targetUserId", otherUserId, "blocked", value);
    }

    public Map<String, Object> listBlocked(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        return ctx.page(
                c, actor, operation, payload, FriendRepository.BLOCKED_USERS, List.of(actor));
    }

    Map<String, Object> relation(Map<String, Object> r) {
        r.put("relationId", r.get("id"));
        return r;
    }

    void relationsChanged(Connection c, long actor, long otherUserId, long id, long version)
            throws Exception {
        FriendRepository.bumpVersions(c, actor, otherUserId);
        ctx.event(
                c,
                "RELATION_CHANGED",
                "RELATION",
                id,
                version,
                List.of(actor, otherUserId));
    }
}
