package com.p2p.server.controller;

import com.p2p.common.social.WireMessage;
import com.p2p.server.exception.SocialException;
import com.p2p.server.network.ClientConnection;
import com.p2p.server.network.DownloadPump;
import com.p2p.server.service.MediaService;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Binds transfers to an authenticated connection and schedules download windows. */
public final class MediaController {
    private final MediaService media;

    private final DownloadPump downloads;

    public MediaController(MediaService media, DownloadPump downloads) {
        this.media = media;
        this.downloads = downloads;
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
            if (!(id instanceof String s) || !c.ownsTransfer(s))
                throw new SocialException("NOT_FOUND", "Lượt truyền không thuộc phiên này");
        }
        Map<String, Object> result = media.execute(c.userId(), type, p, r.getIdempotencyKey());
        if (!Boolean.TRUE.equals(result.get("requiresResume"))
                && Set.of("MEDIA_UPLOAD_INIT", "MEDIA_UPLOAD_RESUME", "MEDIA_DOWNLOAD_INIT")
                        .contains(type)
                && result.get("transferId") instanceof String id) {
            if (media.bindSession(c.userId(), id, c.id())) c.bindTransfer(id);
            else {
                result = new LinkedHashMap<>(result);
                result.put("requiresResume", true);
            }
        }
        c.send(WireMessage.response(r, result));
        if (type.equals("MEDIA_DOWNLOAD_VERIFIED") || type.equals("MEDIA_DOWNLOAD_CANCEL"))
            c.finishDownload(String.valueOf(p.get("transferId")));
        if (!Boolean.TRUE.equals(result.get("requiresResume"))
                && (type.equals("MEDIA_DOWNLOAD_INIT")
                        || type.equals("MEDIA_DOWNLOAD_ACK")
                                && !Boolean.FALSE.equals(result.get("advanced")))) {
            String id =
                    String.valueOf(
                            type.equals("MEDIA_DOWNLOAD_INIT")
                                    ? result.get("transferId")
                                    : p.get("transferId"));
            downloads.schedulePump(c, id);
        }
    }
}
