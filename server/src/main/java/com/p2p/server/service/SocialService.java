package com.p2p.server.service;

import static com.p2p.server.database.SqlHelper.*;
import static com.p2p.server.service.AccessPolicy.*;
import static com.p2p.server.service.RequestFields.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.p2p.server.database.SocialDatabase;
import com.p2p.server.exception.SocialException;

import java.sql.*;
import java.util.*;

/** Routes commands and owns the transaction that commits a mutation and its replay record. */
public final class SocialService {
    private final SocialDatabase db;
    private final ServiceContext ctx;
    private final AuthService auth;
    private final FriendService friends;
    private final PostService posts;
    private final ProfileService profiles;
    private final MessageService messages;
    private final GroupService groups;
    private final NotificationService notifications;
    private final AdminService adminService;

    public SocialService(SocialDatabase db) {
        this.db = db;
        ctx = new ServiceContext();
        auth = new AuthService(ctx, db);
        friends = new FriendService(ctx);
        posts = new PostService(ctx);
        profiles = new ProfileService(ctx);
        messages = new MessageService(ctx);
        groups = new GroupService(ctx);
        notifications = new NotificationService(ctx, posts);
        adminService = new AdminService(ctx, groups, posts);
    }

    void requireImageModeration() {
        ctx.requireImageModeration();
    }

    public void setPresenceProvider(java.util.function.LongPredicate provider) {
        ctx.setPresenceProvider(provider);
    }

    public Map<String, Object> user(long id) throws Exception {
        return auth.user(id);
    }

    public Map<String, Object> register(Map<String, Object> p) throws Exception {
        return auth.register(p);
    }

    public Map<String, Object> login(Map<String, Object> p) throws Exception {
        return auth.login(p);
    }

    public Map<String, Object> changePassword(long actor, Map<String, Object> p) throws Exception {
        return auth.changePassword(actor, p);
    }

    public Map<String, Object> bootstrapAdmin(String username, String displayName, String password)
            throws Exception {
        return auth.bootstrapAdmin(username, displayName, password);
    }

    String hash(Object payload) throws Exception {
        return ctx.hash(payload);
    }

    public Map<String, Object> execute(long actor, String type, Map<String, Object> p, String key)
            throws Exception {
        if (type.equals("AUTH_PASSWORD_CHANGE")) return auth.changePassword(actor, p);
        SocialDatabase.SqlWork<Map<String, Object>> work =
                c -> {
                    active(c, actor);
                    String schema = SCHEMAS.get(type);
                    if (schema == null) throw error("UNSUPPORTED_OPERATION");
                    fields(p, schema);
                    boolean mutation = MUTATIONS.contains(type);
                    String fingerprint = ctx.hash(p);
                    if (mutation) {
                        try {
                            UUID.fromString(key);
                        } catch (Exception e) {
                            throw error("INVALID_REQUEST");
                        }
                        List<Map<String, Object>> old =
                                rows(
                                        c,
                                        "SELECT * FROM idempotency_records WHERE actor_id=? AND operation=? AND `key`=? AND expires_at>?",
                                        actor,
                                        type,
                                        key,
                                        now());
                        if (!old.isEmpty()) {
                            if (!fingerprint.equals(old.get(0).get("payloadHash")))
                                throw error("IDEMPOTENCY_CONFLICT");
                            Map<String, Object> replay =
                                    ctx.mapper()
                                            .readValue(
                                                    (String) old.get(0).get("resultJson"),
                                                    new TypeReference<Map<String, Object>>() {});
                            return replay(c, actor, type, p, replay);
                        }
                    }
                    Map<String, Object> result = dispatch(c, actor, type, p);
                    if (mutation)
                        update(
                                c,
                                "REPLACE INTO idempotency_records(actor_id,operation,`key`,payload_hash,result_json,created_at,expires_at) VALUES(?,?,?,?,?,?,?)",
                                actor,
                                type,
                                key,
                                fingerprint,
                                ctx.mapper().writeValueAsString(result),
                                now(),
                                now() + 604800000L);
                    return result;
                };
        return MUTATIONS.contains(type)
                        || Set.of("ADMIN_REPORT_GET", "GROUP_INVITE_LIST").contains(type)
                ? db.write(work)
                : db.read(work);
    }

    private static final Map<String, String> SCHEMAS = new HashMap<>();
    private static final Set<String> MUTATIONS = new HashSet<>();

    static {
        String[] specs = {
            "AUTH_PASSWORD_CHANGE:currentPassword,newPassword",
            "PROFILE_GET:targetUserId",
            "PROFILE_UPDATE*:displayName,bio,expectedVersion",
            "AVATAR_SET*:mediaId,expectedVersion",
            "USER_SEARCH:query,cursor,limit",
            "RELATION_LIST:kind,cursor,limit",
            "PRESENCE_GET:userIds",
            "FRIEND_REQUEST*:targetUserId",
            "FRIEND_ACCEPT*:relationId,expectedVersion",
            "FRIEND_REJECT*:relationId,expectedVersion",
            "FRIEND_CANCEL*:relationId,expectedVersion",
            "FRIEND_REMOVE*:relationId",
            "BLOCK_SET*:targetUserId,blocked",
            "BLOCK_LIST:cursor,limit",
            "POST_CREATE*:content,visibility,mediaIds",
            "POST_GET:postId",
            "POST_UPDATE*:postId,content,visibility,expectedVersion",
            "POST_DELETE*:postId,expectedVersion",
            "FEED_GET:cursor,limit",
            "PROFILE_POSTS_GET:authorId,cursor,limit",
            "COMMENT_LIST:postId,cursor,limit",
            "COMMENT_CREATE*:postId,content",
            "COMMENT_DELETE*:commentId",
            "LIKE_SET*:postId,liked",
            "CONVERSATION_DIRECT_GET_OR_CREATE*:targetUserId",
            "CONVERSATION_LIST:cursor,limit",
            "MESSAGE_SEND*:conversationId,clientMessageId,content,mediaId",
            "MESSAGE_HISTORY:conversationId,beforeSeq,afterSeq,limit",
            "MESSAGE_LOOKUP:clientMessageId",
            "MESSAGE_DELIVERED*:conversationId,throughSeq",
            "MESSAGE_READ*:conversationId,throughSeq",
            "GROUP_CREATE*:title",
            "GROUP_INVITE*:conversationId,targetUserId",
            "GROUP_INVITE_LIST:cursor,limit",
            "GROUP_INVITE_ACCEPT*:inviteId",
            "GROUP_INVITE_REJECT*:inviteId",
            "GROUP_INVITE_CANCEL*:inviteId",
            "GROUP_MEMBERS_GET:conversationId,cursor,limit",
            "GROUP_RENAME*:conversationId,expectedVersion,title",
            "GROUP_KICK*:conversationId,expectedVersion,userId",
            "GROUP_OWNER_TRANSFER*:conversationId,expectedVersion,userId",
            "GROUP_LEAVE*:conversationId,expectedVersion",
            "GROUP_DISBAND*:conversationId,expectedVersion",
            "NOTIFICATION_LIST:cursor,limit,unreadOnly",
            "NOTIFICATION_READ*:notificationIds",
            "NOTIFICATION_READ_THROUGH*:throughCursor",
            "NOTIFICATION_COUNT:",
            "REPORT_CREATE*:targetType,targetId,reason,description",
            "ADMIN_REPORT_LIST:filter,cursor,limit",
            "ADMIN_REPORT_GET:reportId",
            "ADMIN_REPORT_CLAIM*:reportId,expectedVersion",
            "ADMIN_REPORT_RESOLVE*:reportId,action,reason,expectedVersion",
            "ADMIN_AUDIT_LIST:cursor,limit,filter",
            "ADMIN_AUDIT_GET:auditId",
            "ADMIN_USER_UNSUSPEND*:targetUserId,reason",
            "ADMIN_GROUP_OWNER_TRANSFER*:conversationId,targetUserId,expectedVersion,reason",
            "ADMIN_GROUP_CLOSE*:conversationId,expectedVersion,reason",
            "STATE_SYNC:conversationsCursor,notificationsCursor,includeConversations,includeNotifications,limit"
        };
        for (String spec : specs) {
            int colon = spec.indexOf(':');
            String name = spec.substring(0, colon);
            if (name.endsWith("*")) {
                name = name.substring(0, name.length() - 1);
                MUTATIONS.add(name);
            }
            SCHEMAS.put(name, spec.substring(colon + 1));
        }
    }

    private Map<String, Object> dispatch(Connection c, long a, String t, Map<String, Object> p)
            throws Exception {
        if (t.startsWith("ADMIN_")) adminService.admin(c, a);
        return switch (t) {
            case "PROFILE_GET" -> profiles.getProfile(c, a, p);
            case "PROFILE_UPDATE", "AVATAR_SET" -> profiles.updateProfile(c, a, t, p);
            case "USER_SEARCH" -> profiles.searchUsers(c, a, t, p);
            case "PRESENCE_GET" -> profiles.getPresence(c, a, p);
            case "FRIEND_REQUEST" -> friends.sendFriendRequest(c, a, p);
            case "FRIEND_ACCEPT", "FRIEND_REJECT", "FRIEND_CANCEL", "FRIEND_REMOVE" ->
                    friends.changeFriendship(c, a, t, p);
            case "RELATION_LIST" -> friends.listRelations(c, a, t, p);
            case "BLOCK_SET" -> friends.setBlocked(c, a, p);
            case "BLOCK_LIST" -> friends.listBlocked(c, a, t, p);
            case "POST_CREATE" -> posts.createPost(c, a, p);
            case "POST_GET" -> posts.getPost(c, a, p);
            case "POST_UPDATE", "POST_DELETE" -> posts.changePost(c, a, t, p);
            case "FEED_GET", "PROFILE_POSTS_GET" -> posts.listPosts(c, a, t, p);
            case "COMMENT_CREATE" -> posts.createComment(c, a, p);
            case "COMMENT_DELETE" -> posts.deleteComment(c, a, p);
            case "COMMENT_LIST" -> posts.listComments(c, a, p);
            case "LIKE_SET" -> posts.setLike(c, a, p);
            case "CONVERSATION_DIRECT_GET_OR_CREATE" -> messages.openDirect(c, a, p);
            case "CONVERSATION_LIST" -> messages.listConversations(c, a, p);
            case "MESSAGE_SEND" -> messages.sendMessage(c, a, p);
            case "MESSAGE_LOOKUP" -> messages.lookupMessage(c, a, p);
            case "MESSAGE_HISTORY" -> messages.getHistory(c, a, p);
            case "MESSAGE_READ", "MESSAGE_DELIVERED" -> messages.acknowledge(c, a, t, p);
            case "GROUP_CREATE" -> groups.createGroup(c, a, p);
            case "GROUP_INVITE" -> groups.invite(c, a, p);
            case "GROUP_INVITE_LIST" -> groups.listInvitations(c, a, t, p);
            case "GROUP_INVITE_ACCEPT", "GROUP_INVITE_REJECT", "GROUP_INVITE_CANCEL" ->
                    groups.respondToInvite(c, a, t, p);
            case "GROUP_MEMBERS_GET" -> groups.listMembers(c, a, t, p);
            case "GROUP_RENAME",
                            "GROUP_KICK",
                            "GROUP_OWNER_TRANSFER",
                            "GROUP_LEAVE",
                            "GROUP_DISBAND" ->
                    groups.manageGroup(c, a, t, p);
            case "NOTIFICATION_LIST" -> notifications.listNotifications(c, a, p);
            case "NOTIFICATION_COUNT" -> notifications.countUnread(c, a, p);
            case "NOTIFICATION_READ" -> notifications.markRead(c, a, p);
            case "NOTIFICATION_READ_THROUGH" -> notifications.readThrough(c, a, p);
            case "STATE_SYNC" -> syncState(c, a, p);
            case "REPORT_CREATE" -> adminService.report(c, a, p);
            case "ADMIN_REPORT_LIST" -> adminService.listReports(c, a, t, p);
            case "ADMIN_REPORT_GET" -> adminService.getReport(c, a, p);
            case "ADMIN_REPORT_CLAIM" -> adminService.claimReport(c, a, p);
            case "ADMIN_REPORT_RESOLVE" -> adminService.resolveReport(c, a, p);
            case "ADMIN_USER_UNSUSPEND" -> adminService.unsuspendUser(c, a, p);
            case "ADMIN_GROUP_OWNER_TRANSFER", "ADMIN_GROUP_CLOSE" ->
                    adminService.manageGroup(c, a, t, p);
            case "ADMIN_AUDIT_LIST" -> adminService.listAudit(c, a, t, p);
            case "ADMIN_AUDIT_GET" -> adminService.getAudit(c, a, p);
            default -> throw error("UNSUPPORTED_OPERATION");
        };
    }

    public boolean canSendToConversation(long actor, long conversation) throws Exception {
        return db.read(
                c -> {
                    try {
                        active(c, actor);
                        sendPolicy(c, actor, conversation);
                        return true;
                    } catch (SocialException e) {
                        return false;
                    }
                });
    }

    public boolean canCall(
            long actor, long actorVersion, long target, long targetVersion, long conversation)
            throws Exception {
        return db.read(
                c -> {
                    try {
                        Map<String, Object> sender = current(c, actor), peer = current(c, target);
                        return "ACTIVE".equals(sender.get("status"))
                                && "ACTIVE".equals(peer.get("status"))
                                && lng(sender, "authVersion") == actorVersion
                                && (targetVersion == 0 || lng(peer, "authVersion") == targetVersion)
                                && !rows(
                                                c,
                                                """
                            SELECT 1 FROM conversations v
                            JOIN conversation_members a ON a.conversation_id=v.id AND a.user_id=? AND a.left_at IS NULL
                            JOIN conversation_members b ON b.conversation_id=v.id AND b.user_id=? AND b.left_at IS NULL
                            WHERE v.id=? AND v.kind='DIRECT' AND v.status='ACTIVE' AND v.direct_low_id=? AND v.direct_high_id=?
                            """,
                                                actor,
                                                target,
                                                conversation,
                                                Math.min(actor, target),
                                                Math.max(actor, target))
                                        .isEmpty()
                                && friends(c, actor, target);
                    } catch (SocialException e) {
                        return false;
                    }
                });
    }

    public List<Long> activeRecipientIds(long actor, long conversation) throws Exception {
        return db.read(
                c -> {
                    member(c, actor, conversation);
                    List<Long> ids = new ArrayList<>();
                    for (Map<String, Object> r :
                            rows(
                                    c,
                                    "SELECT m.user_id FROM conversation_members m JOIN users u ON u.id=m.user_id WHERE m.conversation_id=? AND m.left_at IS NULL AND u.status='ACTIVE'",
                                    conversation)) ids.add(lng(r, "userId"));
                    return ids;
                });
    }

    private Map<String, Object> syncState(Connection c, long a, Map<String, Object> p)
            throws Exception {
        Map<String, Object> result =
                map(
                        "currentProfileVersion",
                        current(c, a).get("version"),
                        "relationshipsVersion",
                        current(c, a).get("relationshipsVersion"));
        if (!Boolean.FALSE.equals(p.get("includeConversations")))
            result.put(
                    "conversations",
                    messages.conversations(
                            c,
                            a,
                            map(
                                    "cursor",
                                    p.get("conversationsCursor"),
                                    "limit",
                                    p.getOrDefault("limit", 20))));
        if (!Boolean.FALSE.equals(p.get("includeNotifications")))
            result.put(
                    "notifications",
                    notifications.notifications(
                            c,
                            a,
                            map(
                                    "cursor",
                                    p.get("notificationsCursor"),
                                    "limit",
                                    p.getOrDefault("limit", 20))));
        return result;
    }

    public boolean canAccessMedia(long actor, String media) throws Exception {
        return db.read(
                c -> {
                    try {
                        active(c, actor);
                        Map<String, Object> m = one(c, "SELECT * FROM media WHERE id=?", media);
                        if ("READY".equals(m.get("state")))
                            return lng(m, "ownerId") == actor && lng(m, "expiresAt") > now();
                        if (!"ATTACHED".equals(m.get("state"))) return false;
                        Map<String, Object> b =
                                one(c, "SELECT * FROM media_bindings WHERE media_id=?", media);
                        if (b.get("postId") != null) {
                            posts.post(c, actor, lng(b, "postId"));
                            return true;
                        }
                        if (b.get("messageId") != null) {
                            messages.message(c, actor, lng(b, "messageId"));
                            return true;
                        }
                        long owner = lng(b, "avatarUserId");
                        active(c, owner);
                        return !blocked(c, actor, owner);
                    } catch (SocialException e) {
                        return false;
                    }
                });
    }

    public List<Map<String, Object>> pendingEvents(int limit) throws Exception {
        return db.read(
                c -> {
                    List<Map<String, Object>> list =
                            rows(
                                    c,
                                    "SELECT * FROM outbox_events WHERE dispatched_at IS NULL ORDER BY created_at,event_id LIMIT ?",
                                    Math.max(1, Math.min(100, limit)));
                    for (Map<String, Object> r : list)
                        r.put(
                                "audience",
                                ctx.mapper()
                                        .readValue(
                                                (String) r.get("audienceJson"),
                                                new TypeReference<List<Long>>() {}));
                    return list;
                });
    }

    public void markEventsDispatched(Collection<String> ids) throws Exception {
        db.write(
                c -> {
                    if (!ids.isEmpty()) {
                        String marks = String.join(",", Collections.nCopies(ids.size(), "?"));
                        List<Object> args = new ArrayList<>();
                        args.add(now());
                        args.addAll(ids);
                        update(
                                c,
                                "UPDATE outbox_events SET dispatched_at=?,attempts=attempts+1 WHERE event_id IN ("
                                        + marks
                                        + ")",
                                args.toArray());
                    }
                    return null;
                });
    }

    public Map<String, Object> eventPayload(long recipient, String type, long id, long revision)
            throws Exception {
        return db.read(
                c -> {
                    if (type.equals("SESSION_REVOKED"))
                        return map("userId", id, "authVersion", revision);
                    active(c, recipient);
                    if (type.equals("MESSAGE_CREATED")) return messages.message(c, recipient, id);
                    if (type.equals("RECEIPT_UPDATED")) {
                        member(c, recipient, id);
                        List<Map<String, Object>> receipts =
                                rows(
                                        c,
                                        "SELECT user_id AS actor_id,last_delivered_seq AS delivered_through_seq,last_read_seq AS read_through_seq FROM conversation_members WHERE conversation_id=? AND left_at IS NULL",
                                        id);
                        Map<String, Object> payload =
                                map(
                                        "conversationId",
                                        id,
                                        "receipts",
                                        receipts,
                                        "conversationSeq",
                                        revision);
                        for (Map<String, Object> r : receipts)
                            if (lng(r, "actorId") != recipient) {
                                payload.putAll(r);
                                break;
                            }
                        return payload;
                    }
                    String key =
                            switch (type) {
                                case "POST_INVALIDATED",
                                                "COMMENT_INVALIDATED",
                                                "LIKE_INVALIDATED" ->
                                        "postId";
                                case "RELATION_CHANGED" -> "relationId";
                                case "GROUP_INVITE_CHANGED" -> "inviteId";
                                case "CONVERSATION_INVALIDATED", "RECEIPT_UPDATED" ->
                                        "conversationId";
                                case "PROFILE_INVALIDATED", "SESSION_REVOKED" -> "userId";
                                default -> "resourceId";
                            };
                    return map(key, id, "version", revision);
                });
    }

    Map<String, Object> replay(
            Connection c,
            long actor,
            String type,
            Map<String, Object> request,
            Map<String, Object> result)
            throws Exception {
        boolean allowed = true;
        try {
            if (request.get("postId") instanceof Number id) posts.post(c, actor, id.longValue());
            if (type.startsWith("GROUP_") && result.get("conversationId") instanceof Number id)
                member(c, actor, id.longValue());
        } catch (SocialException e) {
            allowed = false;
        }
        if (!allowed) {
            for (String key :
                    List.of("content", "mediaIds", "title", "count", "likeCount", "commentCount"))
                result.remove(key);
            result.put("resourceUnavailable", true);
        }
        return result;
    }
}
