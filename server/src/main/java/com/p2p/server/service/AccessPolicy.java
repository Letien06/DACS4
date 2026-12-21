package com.p2p.server.service;

import static com.p2p.server.database.SqlHelper.*;
import static com.p2p.server.service.RequestFields.*;

import com.p2p.server.repository.FriendRepository;
import com.p2p.server.repository.GroupRepository;
import com.p2p.server.repository.MessageRepository;
import com.p2p.server.repository.UserRepository;

import java.sql.*;
import java.util.*;

/** Shared user and conversation checks on the caller’s JDBC connection. */
public final class AccessPolicy {
    private AccessPolicy() {}

    public static Map<String, Object> current(Connection c, long actor) throws Exception {
        return UserRepository.current(c, actor);
    }

    public static void active(Connection c, long actor) throws Exception {
        Map<String, Object> u = current(c, actor);
        if (!"ACTIVE".equals(u.get("status"))) throw error("ACCOUNT_SUSPENDED");
    }

    public static boolean blocked(Connection c, long a, long b) throws Exception {
        return !FriendRepository.blocksBetween(c, a, b).isEmpty();
    }

    public static boolean friends(Connection c, long a, long b) throws Exception {
        return !blocked(c, a, b)
                && !FriendRepository.accepted(c, Math.min(a, b), Math.max(a, b)).isEmpty();
    }

    public static void friendship(Connection c, long a, long b) throws Exception {
        if (a == b) throw error("INVALID_REQUEST");
        active(c, b);
        if (!friends(c, a, b)) throw error("FRIENDSHIP_REQUIRED");
    }

    public static Map<String, Object> member(Connection c, long a, long id) throws Exception {
        return GroupRepository.membership(c, a, id);
    }

    public static void sendPolicy(Connection c, long a, long id) throws Exception {
        Map<String, Object> m = member(c, a, id);
        if ("DIRECT".equals(m.get("kind"))) {
            Map<String, Object> other = MessageRepository.otherParticipant(c, id, a);
            friendship(c, a, lng(other, "userId"));
        } else if (lng(GroupRepository.activeCount(c, id), "n") < 2) throw error("INVALID_STATE");
    }

    public static List<Long> recipients(Connection c, long id) throws Exception {
        return GroupRepository.recipients(c, id).stream().map(r -> lng(r, "userId")).toList();
    }

    public static void join(Connection c, long group, long user, String role, long seq)
            throws Exception {
        GroupRepository.joinConversation(c, group, user, role, now(), seq, seq - 1, seq - 1);
    }

    public static List<Long> publicAudience(Connection c) throws Exception {
        return UserRepository.activeUsers(c).stream().map(r -> lng(r, "id")).toList();
    }
}
