package com.p2p.server.service;

import static com.p2p.server.database.SqlHelper.*;
import static com.p2p.server.service.AccessPolicy.*;
import static com.p2p.server.service.RequestFields.*;

import com.p2p.server.repository.GroupRepository;

import java.sql.*;
import java.util.*;

/** Membership, invitations and ownership of group conversations. */
public final class GroupService {
    private final ServiceContext ctx;

    public GroupService(ServiceContext ctx) {
        this.ctx = ctx;
    }

    public Map<String, Object> createGroup(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        String title = text(payload, "title", 60, false);
        long id = GroupRepository.create(c, title, actor, now(), now());
        join(c, id, actor, "OWNER", 1);
        return map("conversationId", id, "title", title, "version", 1);
    }

    public Map<String, Object> invite(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "conversationId"), b = number(payload, "targetUserId");
        owner(c, actor, id);
        friendship(c, actor, b);
        if (!GroupRepository.findMember(c, id, b).isEmpty()) throw error("INVALID_STATE");
        GroupRepository.expireInvites(c, id, now());
        List<Map<String, Object>> old = GroupRepository.findInvite(c, id, b);
        if (!old.isEmpty())
            return map("inviteId", old.get(0).get("id"), "expiresAt", old.get(0).get("expiresAt"));
        if (lng(GroupRepository.memberCount(c, id), "n") >= 20
                || lng(GroupRepository.pendingCount(c, id), "n") >= 19)
            throw error("QUOTA_EXCEEDED");
        long expiry = now() + 604800000;
        long invite = GroupRepository.invite(c, id, actor, b, expiry, now());
        ctx.notifyUser(
                c, b, actor, "GROUP_INVITE", "invite:" + invite, "group_invite_id", invite, 0);
        return map("inviteId", invite, "expiresAt", expiry);
    }

    public Map<String, Object> listInvitations(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        GroupRepository.expireForUser(c, now(), actor);
        return ctx.page(
                c, actor, operation, payload, GroupRepository.INVITES, List.of(actor, actor));
    }

    public Map<String, Object> respondToInvite(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "inviteId");
        Map<String, Object> i = GroupRepository.getInvite(c, id);
        long group = lng(i, "conversationId");
        if (operation.equals("GROUP_INVITE_CANCEL")) owner(c, actor, group);
        else if (lng(i, "inviteeId") != actor) throw error("NOT_FOUND");
        if (!"PENDING".equals(i.get("status")) || lng(i, "expiresAt") <= now())
            throw error("INVALID_STATE");
        String next =
                operation.equals("GROUP_INVITE_ACCEPT")
                        ? "ACCEPTED"
                        : operation.equals("GROUP_INVITE_REJECT") ? "REJECTED" : "CANCELLED";
        if (next.equals("ACCEPTED")) {
            Map<String, Object> v = GroupRepository.getActive(c, group);
            friendship(c, actor, lng(v, "ownerId"));
            if (lng(GroupRepository.memberCount(c, group), "n") >= 20)
                throw error("QUOTA_EXCEEDED");
            join(c, group, actor, "MEMBER", lng(v, "lastSeq") + 1);
            GroupRepository.bumpVersion(c, group);
        }
        GroupRepository.resolveInvite(c, next, id);
        ctx.event(
                c,
                "GROUP_INVITE_CHANGED",
                "GROUP_INVITE",
                id,
                1,
                List.of(actor, lng(i, "inviterId")));
        return map("inviteId", id, "status", next, "conversationId", group);
    }

    public Map<String, Object> listMembers(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "conversationId");
        member(c, actor, id);
        return ctx.page(c, actor, operation + id, payload, GroupRepository.MEMBERS, List.of(id));
    }

    public Map<String, Object> manageGroup(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "conversationId");
        Map<String, Object> v = GroupRepository.getById(c, id);
        member(c, actor, id);
        version(v, payload);
        List<Long> audience = recipients(c, id);
        if (!operation.equals("GROUP_LEAVE")) owner(c, actor, id);
        switch (operation) {
            case "GROUP_RENAME" -> GroupRepository.rename(c, text(payload, "title", 60, false), id);
            case "GROUP_KICK" -> {
                long target = number(payload, "userId");
                if (target == actor) throw error("INVALID_REQUEST");
                member(c, target, id);
                GroupRepository.endMembership(c, now(), id, target);
            }
            case "GROUP_OWNER_TRANSFER" -> transferOwner(c, id, actor, number(payload, "userId"));
            case "GROUP_LEAVE" -> {
                if (lng(v, "ownerId") == actor) {
                    if (audience.size() > 1) throw error("INVALID_STATE");
                    closeGroup(c, id);
                } else GroupRepository.endMembership(c, now(), id, actor);
            }
            case "GROUP_DISBAND" -> closeGroup(c, id);
        }
        GroupRepository.bumpVersion(c, id);
        ctx.event(
                c, "CONVERSATION_INVALIDATED", "CONVERSATION", id, lng(v, "version") + 1, audience);
        return map("conversationId", id, "version", lng(v, "version") + 1);
    }

    Map<String, Object> owner(Connection c, long actor, long group) throws Exception {
        Map<String, Object> m = member(c, actor, group);
        if (!"GROUP".equals(m.get("kind")) || !"OWNER".equals(m.get("role")))
            throw error("ACTION_FORBIDDEN");
        return m;
    }

    void closeGroup(Connection c, long id) throws Exception {
        GroupRepository.close(c, id);
        GroupRepository.endMemberships(c, now(), id);
        GroupRepository.cancelInvites(c, id);
    }

    void transferOwner(Connection c, long id, long previous, long target) throws Exception {
        if (previous == target) throw error("INVALID_REQUEST");
        active(c, target);
        member(c, target, id);
        GroupRepository.demote(c, id, previous);
        GroupRepository.promote(c, id, target);
        GroupRepository.setOwner(c, target, id);
    }
}
