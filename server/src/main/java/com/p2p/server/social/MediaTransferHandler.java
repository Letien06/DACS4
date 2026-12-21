package com.p2p.server.social;

import com.p2p.common.social.WireMessage;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;

/** Binds transfers to an authenticated connection and schedules download windows. */
final class MediaTransferHandler {
    private final MediaService media;
    private final Executor storage;

    MediaTransferHandler(MediaService media, Executor storage) {
        this.media = media;
        this.storage = storage;
    }

    void handleMedia(ClientConnection c, WireMessage r) throws Exception {
        String type = r.getType();
        Map<String, Object> p = r.getPayload();
        if (type.contains("CHUNK")
                || type.equals("MEDIA_UPLOAD_COMMIT")
                || type.equals("MEDIA_DOWNLOAD_ACK")
                || type.equals("MEDIA_DOWNLOAD_VERIFIED")
                || type.equals("MEDIA_DOWNLOAD_CANCEL")) {
            Object id = p.get("transferId");
            if (!(id instanceof String s) || !c.transfers.contains(s))
                throw new SocialException("NOT_FOUND", "Lượt truyền không thuộc phiên này");
        }
        Map<String, Object> result = media.execute(c.userId, type, p, r.getIdempotencyKey());
        if (!Boolean.TRUE.equals(result.get("requiresResume"))
                && Set.of("MEDIA_UPLOAD_INIT", "MEDIA_UPLOAD_RESUME", "MEDIA_DOWNLOAD_INIT")
                        .contains(type)
                && result.get("transferId") instanceof String id) {
            if (media.bindSession(c.userId, id, c.id)) c.transfers.add(id);
            else {
                result = new LinkedHashMap<>(result);
                result.put("requiresResume", true);
            }
        }
        c.send(WireMessage.response(r, result));
        if (type.equals("MEDIA_DOWNLOAD_VERIFIED") || type.equals("MEDIA_DOWNLOAD_CANCEL"))
            c.pumps.remove(String.valueOf(p.get("transferId")));
        if (!Boolean.TRUE.equals(result.get("requiresResume"))
                && (type.equals("MEDIA_DOWNLOAD_INIT")
                        || type.equals("MEDIA_DOWNLOAD_ACK")
                                && !Boolean.FALSE.equals(result.get("advanced")))) {
            String id =
                    String.valueOf(
                            type.equals("MEDIA_DOWNLOAD_INIT")
                                    ? result.get("transferId")
                                    : p.get("transferId"));
            schedulePump(c, id);
        }
    }

    /** Coalesce duplicate ACKs: at most one queued/running worker per session transfer. */
    private void schedulePump(ClientConnection c, String id) {
        ClientConnection.PumpWork work =
                c.pumps.computeIfAbsent(id, k -> new ClientConnection.PumpWork());
        work.pending.set(true);
        if (!work.scheduled.compareAndSet(false, true)) return;
        try {
            storage.execute(
                    () -> {
                        try {
                            while (work.pending.getAndSet(false)
                                    && !c.dead.get()
                                    && !c.revoked.get()) pump(c, id);
                        } finally {
                            work.scheduled.set(false);
                            if (work.pending.get() && !c.dead.get() && !c.revoked.get())
                                schedulePump(c, id);
                        }
                    });
        } catch (RejectedExecutionException e) {
            work.pending.set(false);
            work.scheduled.set(false);
            try {
                if (media.abortDownload(c.userId, id, "SERVER_BUSY"))
                    SocialServer.safeSend(
                            c,
                            WireMessage.event(
                                    "MEDIA_DOWNLOAD_FAILED",
                                    Map.of("transferId", id, "errorCode", "SERVER_BUSY")),
                            Map.of());
            } catch (Exception ignored) {
            }
        }
    }

    private void pump(ClientConnection c, String id) {
        try {
            if (c.dead.get() || c.userId == 0) return;
            for (Map<String, Object> chunk : media.downloadWindow(c.userId, id))
                c.send(WireMessage.event("MEDIA_DOWNLOAD_CHUNK", chunk));
            Map<String, Object> complete = media.completion(c.userId, id);
            if (!complete.isEmpty()) c.send(WireMessage.event("MEDIA_DOWNLOAD_COMPLETE", complete));
        } catch (Exception e) {
            String code = e instanceof SocialException se ? se.code() : "IO_ERROR";
            try {
                if (media.abortDownload(c.userId, id, code))
                    SocialServer.safeSend(
                            c,
                            WireMessage.event(
                                    "MEDIA_DOWNLOAD_FAILED",
                                    Map.of("transferId", id, "errorCode", code)),
                            Map.of());
            } catch (Exception ignored) {
            }
        }
    }
}
