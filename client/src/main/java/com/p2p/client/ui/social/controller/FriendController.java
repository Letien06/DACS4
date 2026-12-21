package com.p2p.client.ui.social.controller;

import com.p2p.client.ui.social.service.RequestService;
import static com.p2p.client.ui.social.Values.of;

/** Friendship commands shared by search, profiles and the invitation lists. */
public final class FriendController {
    private final RequestService requests;

    public FriendController(RequestService requests) {
        this.requests = requests;
    }

    public void sendFriendRequest(long targetUserId, Runnable onSuccess) {
        requests.mutate("FRIEND_REQUEST", of("targetUserId", targetUserId), null, r -> onSuccess.run());
    }

    public void accept(long relationId, long version, Runnable onSuccess) {
        changeInvitation("FRIEND_ACCEPT", relationId, version, onSuccess);
    }

    public void reject(long relationId, long version, Runnable onSuccess) {
        changeInvitation("FRIEND_REJECT", relationId, version, onSuccess);
    }

    public void cancel(long relationId, long version, Runnable onSuccess) {
        changeInvitation("FRIEND_CANCEL", relationId, version, onSuccess);
    }

    private void changeInvitation(String type, long relationId, long version, Runnable onSuccess) {
        requests.mutate(type, of("relationId", relationId, "expectedVersion", version), null, r -> onSuccess.run());
    }

    public void remove(long relationId, Runnable onSuccess) {
        requests.mutate("FRIEND_REMOVE", of("relationId", relationId), null, r -> onSuccess.run());
    }

    public void setBlocked(long targetUserId, boolean blocked, Runnable onSuccess) {
        requests.mutate("BLOCK_SET", of("targetUserId", targetUserId, "blocked", blocked), null, r -> onSuccess.run());
    }
}
