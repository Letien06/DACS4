package com.p2p.server.social.service;

import static com.p2p.server.social.database.SqlHelper.*;
import static com.p2p.server.social.service.AccessPolicy.*;
import static com.p2p.server.social.service.RequestFields.*;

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
        long id =
                insert(
                        c,
                        "INSERT INTO conversations(kind,title,owner_id,created_at,last_activity_at) VALUES('GROUP',?,?,?,?)",
                        title,
                        actor,
                        now(),
                        now());
        join(c, id, actor, "OWNER", 1);
        return map("conversationId", id, "title", title, "version", 1);
    }

    public Map<String, Object> invite(Connection c, long actor, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "conversationId"), b = number(payload, "targetUserId");
        owner(c, actor, id);
        friendship(c, actor, b);
        if (!rows(
                        c,
                        "SELECT 1 FROM conversation_members WHERE conversation_id=? AND user_id=? AND left_at IS NULL",
                        id,
                        b)
                .isEmpty()) throw error("INVALID_STATE");
        update(
                c,
                "UPDATE group_invites SET status='EXPIRED' WHERE conversation_id=? AND expires_at<? AND status='PENDING'",
                id,
                now());
        List<Map<String, Object>> old =
                rows(
                        c,
                        "SELECT * FROM group_invites WHERE conversation_id=? AND invitee_id=? AND status='PENDING'",
                        id,
                        b);
        if (!old.isEmpty())
            return map("inviteId", old.get(0).get("id"), "expiresAt", old.get(0).get("expiresAt"));
        if (lng(
                                one(
                                        c,
                                        "SELECT count(*) n FROM conversation_members WHERE conversation_id=? AND left_at IS NULL",
                                        id),
                                "n")
                        >= 20
                || lng(
                                one(
                                        c,
                                        "SELECT count(*) n FROM group_invites WHERE conversation_id=? AND status='PENDING'",
                                        id),
                                "n")
                        >= 19) throw error("QUOTA_EXCEEDED");
        long expiry = now() + 604800000;
        long invite =
                insert(
                        c,
                        "INSERT INTO group_invites(conversation_id,inviter_id,invitee_id,status,expires_at,created_at) VALUES(?,?,?,'PENDING',?,?)",
                        id,
                        actor,
                        b,
                        expiry,
                        now());
        ctx.notifyUser(
                c, b, actor, "GROUP_INVITE", "invite:" + invite, "group_invite_id", invite, 0);
        return map("inviteId", invite, "expiresAt", expiry);
    }

    public Map<String, Object> listInvitations(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        update(
                c,
                "UPDATE group_invites SET status='EXPIRED' WHERE status='PENDING' AND expires_at<=? AND(invitee_id=? OR conversation_id IN(SELECT id FROM conversations WHERE owner_id=?))",
                now(),
                actor,
                actor);
        return ctx.page(
                c,
                actor,
                operation,
                payload,
                "SELECT i.*,v.title FROM group_invites i JOIN conversations v ON v.id=i.conversation_id WHERE(i.invitee_id=? OR v.owner_id=?) AND i.id<? ORDER BY i.id DESC",
                List.of(actor, actor));
    }

    public Map<String, Object> respondToInvite(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "inviteId");
        Map<String, Object> i = one(c, "SELECT * FROM group_invites WHERE id=?", id);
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
            Map<String, Object> v =
                    one(c, "SELECT * FROM conversations WHERE id=? AND status='ACTIVE'", group);
            friendship(c, actor, lng(v, "ownerId"));
            if (lng(
                            one(
                                    c,
                                    "SELECT count(*) n FROM conversation_members WHERE conversation_id=? AND left_at IS NULL",
                                    group),
                            "n")
                    >= 20) throw error("QUOTA_EXCEEDED");
            join(c, group, actor, "MEMBER", lng(v, "lastSeq") + 1);
            update(c, "UPDATE conversations SET version=version+1 WHERE id=?", group);
        }
        update(c, "UPDATE group_invites SET status=? WHERE id=?", next, id);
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
        return ctx.page(
                c,
                actor,
                operation + id,
                payload,
                "SELECT m.id,m.user_id,m.role,p.display_name FROM conversation_members m JOIN profiles p ON p.user_id=m.user_id WHERE m.conversation_id=? AND m.left_at IS NULL AND m.id<? ORDER BY m.id DESC",
                List.of(id));
    }

    public Map<String, Object> manageGroup(
            Connection c, long actor, String operation, Map<String, Object> payload)
            throws Exception {
        long id = number(payload, "conversationId");
        Map<String, Object> v =
                one(
                        c,
                        "SELECT * FROM conversations WHERE id=? AND kind='GROUP' AND status='ACTIVE'",
                        id);
        member(c, actor, id);
        version(v, payload);
        List<Long> audience = recipients(c, id);
        if (!operation.equals("GROUP_LEAVE")) owner(c, actor, id);
        switch (operation) {
            case "GROUP_RENAME" ->
                    update(
                            c,
                            "UPDATE conversations SET title=? WHERE id=?",
                            text(payload, "title", 60, false),
                            id);
            case "GROUP_KICK" -> {
                long target = number(payload, "userId");
                if (target == actor) throw error("INVALID_REQUEST");
                member(c, target, id);
                update(
                        c,
                        "UPDATE conversation_members SET left_at=? WHERE conversation_id=? AND user_id=? AND left_at IS NULL",
                        now(),
                        id,
                        target);
            }
            case "GROUP_OWNER_TRANSFER" -> transferOwner(c, id, actor, number(payload, "userId"));
            case "GROUP_LEAVE" -> {
                if (lng(v, "ownerId") == actor) {
                    if (audience.size() > 1) throw error("INVALID_STATE");
                    closeGroup(c, id);
                } else
                    update(
                            c,
                            "UPDATE conversation_members SET left_at=? WHERE conversation_id=? AND user_id=? AND left_at IS NULL",
                            now(),
                            id,
                            actor);
            }
            case "GROUP_DISBAND" -> closeGroup(c, id);
        }
        update(c, "UPDATE conversations SET version=version+1 WHERE id=?", id);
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
        update(c, "UPDATE conversations SET status='CLOSED' WHERE id=?", id);
        update(
                c,
                "UPDATE conversation_members SET left_at=? WHERE conversation_id=? AND left_at IS NULL",
                now(),
                id);
        update(
                c,
                "UPDATE group_invites SET status='CANCELLED' WHERE conversation_id=? AND status='PENDING'",
                id);
    }

    void transferOwner(Connection c, long id, long previous, long target) throws Exception {
        if (previous == target) throw error("INVALID_REQUEST");
        active(c, target);
        member(c, target, id);
        update(
                c,
                "UPDATE conversation_members SET role='MEMBER' WHERE conversation_id=? AND user_id=? AND left_at IS NULL",
                id,
                previous);
        update(
                c,
                "UPDATE conversation_members SET role='OWNER' WHERE conversation_id=? AND user_id=? AND left_at IS NULL",
                id,
                target);
        update(c, "UPDATE conversations SET owner_id=? WHERE id=?", target, id);
    }
}
