package com.p2p.server.network;

import com.p2p.common.social.WireMessage;
import com.p2p.server.exception.SocialException;
import com.p2p.server.service.MediaService;

import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

public final class DownloadPump {
    private final MediaService media;
    private final Executor storage;

    DownloadPump(MediaService media, Executor storage) {
        this.media = media;
        this.storage = storage;
    }

    /** Coalesce duplicate ACKs: at most one queued/running worker per session transfer. */
    public void schedulePump(ClientConnection c, String id) {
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
