package com.p2p.server.network;

import com.p2p.common.social.WireCodec;
import com.p2p.common.social.WireMessage;

import java.io.*;
import java.net.Socket;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.*;

/** A single TCP peer. The reader and writer share a bounded two-priority queue. */
public final class ClientConnection implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(SocialServer.class.getName());

    private final SocialServer server;
    private final Executor io;

    static final class PumpWork {
        final AtomicBoolean scheduled = new AtomicBoolean(), pending = new AtomicBoolean();
    }

    final String id = UUID.randomUUID().toString();
    final Socket socket;
    final long created = System.nanoTime();
    volatile long lastRead = created, userId, authVersion, udpEpoch, drainStarted;
    volatile boolean negotiated, draining;
    final AtomicBoolean dead = new AtomicBoolean(), revoked = new AtomicBoolean();
    final Set<String> transfers = ConcurrentHashMap.newKeySet();
    final Set<Long> postWatches = ConcurrentHashMap.newKeySet();
    final ConcurrentMap<String, PumpWork> pumps = new ConcurrentHashMap<>();
    final ArrayDeque<byte[]> high = new ArrayDeque<>(), low = new ArrayDeque<>();
    int bytes;

    ClientConnection(Socket socket, SocialServer server, Executor io) {
        this.server = server;
        this.io = io;
        this.socket = socket;
    }

    void read() {
        try {
            socket.setSoTimeout(15000);
            socket.setTcpNoDelay(true);
            io.execute(this::write);
            DataInputStream input = new DataInputStream(socket.getInputStream());
            while (!dead.get() && !draining) {
                WireMessage r = WireCodec.read(input);
                if (r == null) break;
                lastRead = System.nanoTime();
                server.handle(this, r);
            }
        } catch (Exception e) {
            if (!dead.get())
                LOG.fine("Connection ended " + id + " " + e.getClass().getSimpleName());
        } finally {
            if (!draining) close();
        }
    }

    public void send(WireMessage m) throws IOException {
        byte[] encoded = WireCodec.encode(m);
        boolean overflow;
        synchronized (high) {
            if (dead.get()) throw new EOFException("Closed connection");
            overflow =
                    high.size() + low.size() >= 256 || bytes + encoded.length + 4 > 8 * 1024 * 1024;
            if (!overflow) {
                (m.getType().equals("MEDIA_DOWNLOAD_CHUNK") ? low : high).add(encoded);
                bytes += encoded.length + 4;
                high.notifyAll();
            }
        }
        if (overflow) {
            close();
            throw new IOException("Slow client queue exceeded");
        }
    }

    public void sendLast(WireMessage m) throws IOException {
        send(m);
        drainAndClose();
    }

    public void drainAndClose() {
        synchronized (high) {
            if (!draining) {
                drainStarted = System.nanoTime();
                draining = true;
            }
            high.notifyAll();
        }
    }

    void write() {
        boolean flushed = false;
        try {
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            int burst = 0;
            while (!dead.get()) {
                byte[] b;
                synchronized (high) {
                    while (high.isEmpty() && low.isEmpty() && !dead.get() && !draining) high.wait();
                    if (dead.get()) return;
                    if (high.isEmpty() && low.isEmpty() && draining) break;
                    b =
                            !high.isEmpty() && (burst++ < 8 || low.isEmpty())
                                    ? high.remove()
                                    : low.remove();
                    if (burst > 8) burst = 0;
                    bytes -= b.length + 4;
                }
                out.writeInt(b.length);
                out.write(b);
                out.flush();
            }
            flushed = draining;
        } catch (Exception ignored) {
        } finally {
            close(!flushed);
        }
    }

    @Override
    public void close() {
        close(true);
    }

    void close(boolean abortive) {
        if (!dead.compareAndSet(false, true)) {
            if (abortive) closeTransport(true);
            return;
        }
        synchronized (high) {
            high.clear();
            low.clear();
            bytes = 0;
            high.notifyAll();
        }
        server.revoke(this);
        try {
            closeTransport(abortive);
        } finally {
            server.release(this);
        }
    }

    private void closeTransport(boolean abortive) {
        try {
            if (abortive) socket.setSoLinger(true, 0);
            socket.close();
        } catch (IOException ignored) {
        }
    }

    public long userId() {
        return userId;
    }

    public long authVersion() {
        return authVersion;
    }

    public String id() {
        return id;
    }

    public boolean negotiated() {
        return negotiated;
    }

    public void markNegotiated() {
        negotiated = true;
    }

    public String remoteHost() {
        return socket.getInetAddress().getHostAddress();
    }

    public boolean ownsTransfer(String id) {
        return transfers.contains(id);
    }

    public void bindTransfer(String id) {
        transfers.add(id);
    }

    public void finishDownload(String id) {
        pumps.remove(id);
    }

    public void watchPost(long id) {
        if (postWatches.size() >= 500) postWatches.clear();
        postWatches.add(id);
    }
}
