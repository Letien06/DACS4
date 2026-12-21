package com.p2p.server.social;

import com.p2p.common.social.*;
import com.p2p.server.network.social.ServerMonitor;
import com.p2p.server.network.social.UdpService;
import com.p2p.server.ops.ApplicationLock;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.*;

/** Central authenticated plain TCP runtime. Legacy MiniChat remains separately runnable. */
public final class SocialServer implements AutoCloseable, UdpService.Host {
    private static final Logger LOG = Logger.getLogger(SocialServer.class.getName());
    private final Config config;
    private final SocialDatabase db;
    private final SocialService service;
    private final MediaService media;
    private final ConcurrentMap<String, ClientConnection> connections = new ConcurrentHashMap<>();
    private final ConcurrentMap<Long, ClientConnection> users = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, UdpService.Session> udpSessions = new ConcurrentHashMap<>();
    private final Semaphore permits;
    private final RequestRouter router;
    private final ExecutorService io, storage;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
    private final AtomicBoolean closed = new AtomicBoolean(), started = new AtomicBoolean();
    private final RateLimiter limits = new RateLimiter();
    private final CallSignalHandler calls;
    private final EventDispatcher dispatcher;
    private final ApplicationLock applicationLock;
    private ServerSocket listener;
    private UdpService udp;

    public record Config(
            Path databasePath,
            Path storageRoot,
            String bind,
            int tcpPort,
            int discoveryPort,
            int typingPort,
            int maxConnections,
            long userQuota,
            long serverQuota,
            boolean imageModerationRequired,
            MySqlSettings mysql) {
        public Config(
                Path databasePath,
                Path storageRoot,
                String bind,
                int tcpPort,
                int discoveryPort,
                int typingPort,
                int maxConnections,
                long userQuota,
                long serverQuota,
                boolean imageModerationRequired) {
            this(
                    databasePath,
                    storageRoot,
                    bind,
                    tcpPort,
                    discoveryPort,
                    typingPort,
                    maxConnections,
                    userQuota,
                    serverQuota,
                    imageModerationRequired,
                    null);
        }

        public SocialDatabase openDatabase() throws Exception {
            return mysql == null ? new SocialDatabase(databasePath) : new SocialDatabase(mysql);
        }

        public String databaseLabel() {
            return mysql == null ? "SQLite " + databasePath.toAbsolutePath() : mysql.toString();
        }

        /** Compatibility constructor for the inherited application's isolated test fixtures. */
        public Config(
                Path databasePath,
                Path storageRoot,
                String bind,
                int tcpPort,
                int discoveryPort,
                int typingPort,
                int maxConnections,
                long userQuota,
                long serverQuota) {
            this(
                    databasePath,
                    storageRoot,
                    bind,
                    tcpPort,
                    discoveryPort,
                    typingPort,
                    maxConnections,
                    userQuota,
                    serverQuota,
                    false);
        }

        public static Config load(Path file) throws Exception {
            Properties p = new Properties();
            try (InputStream in = Files.newInputStream(file)) {
                p.load(in);
            }
            Path base =
                    file.toAbsolutePath()
                            .getParent()
                            .resolve(p.getProperty("app.root", "../.."))
                            .normalize();
            String engine = p.getProperty("database.engine", "sqlite");
            if (!Set.of("mysql", "sqlite").contains(engine))
                throw new IOException("Unknown database.engine");
            MySqlSettings mysql =
                    engine.equals("mysql")
                            ? new MySqlSettings(
                                    base.resolve(
                                            p.getProperty(
                                                    "database.mysql.client",
                                                    "data/mysql-local/client.local")))
                            : null;
            return new Config(
                    base.resolve(p.getProperty("database.path", "data/social-network.db")),
                    base.resolve(p.getProperty("storage.root", "data/media")),
                    p.getProperty("server.bind", "0.0.0.0"),
                    integer(p, "server.tcp.port", 5000, 1, 65535),
                    integer(p, "server.udp.discovery.port", 5001, 1, 65535),
                    integer(p, "server.udp.realtime.port", 5002, 1, 65535),
                    integer(p, "server.max.connections", 50, 1, 100),
                    longValue(p, "media.user.quota.bytes", 200L * 1024 * 1024),
                    longValue(p, "media.server.quota.bytes", 10L * 1024 * 1024 * 1024),
                    true,
                    mysql);
        }

        private static int integer(Properties p, String key, int fallback, int min, int max) {
            int v = Integer.parseInt(p.getProperty(key, String.valueOf(fallback)));
            if (v < min || v > max) throw new IllegalArgumentException("Invalid " + key);
            return v;
        }

        private static long longValue(Properties p, String key, long fallback) {
            long v = Long.parseLong(p.getProperty(key, String.valueOf(fallback)));
            if (v <= 0) throw new IllegalArgumentException("Invalid " + key);
            return v;
        }
    }

    public SocialServer(Config config) throws Exception {
        this(config, new OpenAiImageModerator());
    }

    public SocialServer(Config config, ImageModerator classifier) throws Exception {
        this.config = config;
        applicationLock =
                ApplicationLock.acquire(config.databasePath().toAbsolutePath().getParent());
        permits = new Semaphore(config.maxConnections());
        io =
                new ThreadPoolExecutor(
                        config.maxConnections() * 2,
                        config.maxConnections() * 2,
                        0,
                        TimeUnit.MILLISECONDS,
                        new ArrayBlockingQueue<>(config.maxConnections() * 2),
                        new ThreadPoolExecutor.AbortPolicy());
        storage =
                new ThreadPoolExecutor(
                        4,
                        4,
                        0,
                        TimeUnit.MILLISECONDS,
                        new ArrayBlockingQueue<>(128),
                        r -> new Thread(r, "social-storage"),
                        new ThreadPoolExecutor.AbortPolicy());
        SocialDatabase opened = null;
        try {
            db = opened = config.openDatabase();
            service = new SocialService(db);
            calls = new CallSignalHandler(service, users, limits, closed);
            dispatcher = new EventDispatcher(service, users, closed, this::revoke);
            service.setPresenceProvider(id -> users.containsKey(id));
            media =
                    new MediaService(
                            db,
                            service,
                            config.storageRoot(),
                            config.userQuota(),
                            config.serverQuota(),
                            config.imageModerationRequired() ? classifier : null);
            router =
                    new RequestRouter(
                            this, users, calls, limits, new MediaTransferHandler(media, storage));
        } catch (Exception e) {
            if (opened != null) opened.close();
            applicationLock.close();
            io.shutdownNow();
            storage.shutdownNow();
            scheduler.shutdownNow();
            throw e;
        }
    }

    public SocialService service() {
        return service;
    }

    public SocialDatabase database() {
        return db;
    }

    public int tcpPort() {
        return listener == null ? config.tcpPort() : listener.getLocalPort();
    }

    public int discoveryPort() {
        return udp == null ? config.discoveryPort() : udp.getDiscoveryPort();
    }

    public int typingPort() {
        return udp == null ? config.typingPort() : udp.getTypingPort();
    }

    public int connectionCount() {
        return connections.size();
    }

    public int authenticatedCount() {
        return users.size();
    }

    public boolean isClosed() {
        return closed.get();
    }

    public record ClientSessionInfo(
            String connectionId,
            long userId,
            String username,
            String remoteAddress,
            boolean authenticated) {}

    public List<ClientSessionInfo> activeSessions() {
        List<ClientSessionInfo> list = new ArrayList<>();
        for (ClientConnection c : connections.values()) {
            String addr =
                    c.socket != null && c.socket.getRemoteSocketAddress() != null
                            ? c.socket.getRemoteSocketAddress().toString()
                            : "unknown";
            String uname = "";
            if (c.userId > 0) {
                try {
                    Map<String, Object> u = service.user(c.userId);
                    uname = String.valueOf(u.getOrDefault("username", "user#" + c.userId));
                } catch (Exception ignored) {
                    uname = "user#" + c.userId;
                }
            }
            list.add(new ClientSessionInfo(c.id, c.userId, uname, addr, c.userId > 0));
        }
        return list;
    }

    public boolean disconnectSession(String connectionId) {
        ClientConnection c = connections.get(connectionId);
        if (c != null) {
            c.close();
            return true;
        }
        return false;
    }

    public Map<String, Object> queryMetrics() {
        Map<String, Object> m = new LinkedHashMap<>();
        try {
            db.read(
                    conn -> {
                        try (java.sql.Statement s = conn.createStatement()) {
                            try (java.sql.ResultSet r =
                                    s.executeQuery(
                                            "SELECT count(*) FROM users WHERE status='ACTIVE'")) {
                                m.put("totalUsers", r.next() ? r.getLong(1) : 0L);
                            }
                            try (java.sql.ResultSet r =
                                    s.executeQuery(
                                            "SELECT count(*) FROM conversations WHERE status='ACTIVE'")) {
                                m.put("totalConversations", r.next() ? r.getLong(1) : 0L);
                            }
                            try (java.sql.ResultSet r =
                                    s.executeQuery("SELECT count(*) FROM messages")) {
                                m.put("totalMessages", r.next() ? r.getLong(1) : 0L);
                            }
                            try (java.sql.ResultSet r =
                                    s.executeQuery("SELECT count(*) FROM image_moderations")) {
                                m.put("totalModerated", r.next() ? r.getLong(1) : 0L);
                            }
                            try (java.sql.ResultSet r =
                                    s.executeQuery(
                                            "SELECT count(*) FROM image_moderations WHERE status='CLEAR'")) {
                                m.put("modClear", r.next() ? r.getLong(1) : 0L);
                            }
                            try (java.sql.ResultSet r =
                                    s.executeQuery(
                                            "SELECT count(*) FROM image_moderations WHERE status='WARNING'")) {
                                m.put("modWarning", r.next() ? r.getLong(1) : 0L);
                            }
                            try (java.sql.ResultSet r =
                                    s.executeQuery(
                                            "SELECT count(*) FROM image_moderations WHERE status='BLOCKED'")) {
                                m.put("modBlocked", r.next() ? r.getLong(1) : 0L);
                            }
                            try (java.sql.ResultSet r =
                                    s.executeQuery(
                                            "SELECT count(*) FROM image_moderations WHERE status='UNAVAILABLE'")) {
                                m.put("modUnavailable", r.next() ? r.getLong(1) : 0L);
                            }
                        }
                        return null;
                    });
        } catch (Exception ignored) {
        }
        return m;
    }

    public void start() throws Exception {
        if (!started.compareAndSet(false, true) || closed.get())
            throw new IllegalStateException("Server already started/closed");
        try {
            listener = new ServerSocket();
            listener.bind(new InetSocketAddress(config.bind(), config.tcpPort()));
            udp =
                    new UdpService(
                            this,
                            "social-java-v2",
                            "VKU Social",
                            tcpPort(),
                            config.discoveryPort(),
                            config.typingPort());
            udp.start();
            scheduler.scheduleAtFixedRate(
                    dispatcher::dispatchEvents, 50, 100, TimeUnit.MILLISECONDS);
            scheduler.scheduleAtFixedRate(this::monitor, 1, 1, TimeUnit.SECONDS);
            scheduler.scheduleAtFixedRate(
                    () -> {
                        try {
                            media.cleanup();
                            for (Map<String, Object> failure : media.drainFailedDownloads()) {
                                ClientConnection c =
                                        users.get(((Number) failure.get("userId")).longValue());
                                if (c != null)
                                    safeSend(
                                            c,
                                            WireMessage.event(
                                                    "MEDIA_DOWNLOAD_FAILED",
                                                    Map.of(
                                                            "transferId",
                                                            failure.get("transferId"),
                                                            "errorCode",
                                                            failure.get("errorCode"))),
                                            Map.of());
                            }
                        } catch (Exception e) {
                            LOG.log(Level.WARNING, "Media cleanup failed", e);
                        }
                    },
                    5,
                    5,
                    TimeUnit.SECONDS);
            LOG.info(
                    "VKU Social TCP="
                            + tcpPort()
                            + " UDP discovery="
                            + discoveryPort()
                            + " typing="
                            + typingPort()
                            + " database="
                            + config.databaseLabel());
            while (!closed.get()) {
                try {
                    Socket socket = listener.accept();
                    if (!permits.tryAcquire()) {
                        socket.close();
                        continue;
                    }
                    ClientConnection c = new ClientConnection(socket, this, io);
                    connections.put(c.id, c);
                    try {
                        io.execute(c::read);
                    } catch (RejectedExecutionException e) {
                        c.close();
                    }
                } catch (SocketException e) {
                    if (!closed.get()) throw e;
                }
            }
        } catch (Exception e) {
            close();
            throw e;
        }
    }

    void handle(ClientConnection c, WireMessage request) {
        router.handle(c, request);
    }

    Map<String, Object> rotateUdp(ClientConnection c) throws SocialException {
        synchronized (users) {
            if (c.revoked.get() || c.dead.get() || c.userId == 0)
                throw new SocialException("UNAUTHENTICATED", "Phiên đã bị thu hồi");
            UdpService.Session previous = udpSessions.remove(c.id);
            if (previous != null) previous.active = false;
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            long epoch = ++c.udpEpoch, expires = System.currentTimeMillis() + 1800000;
            UdpService.Session session =
                    new UdpService.Session(
                            c.id, c.userId, c.socket.getInetAddress(), epoch, key, expires);
            udpSessions.put(c.id, session);
            return Map.of(
                    "sessionId",
                    c.id,
                    "keyEpoch",
                    epoch,
                    "udpKey",
                    Base64.getEncoder().encodeToString(key),
                    "keyExpiresAt",
                    expires,
                    "serverUdpPort",
                    typingPort(),
                    "serverTime",
                    System.currentTimeMillis());
        }
    }

    @Override
    public UdpService.Session session(String id) {
        return id == null ? null : udpSessions.get(id);
    }

    @Override
    public Collection<UdpService.Session> recipients(UdpService.Session sender, long conversation) {
        try {
            if (!service.canSendToConversation(sender.userId, conversation)) return List.of();
            List<UdpService.Session> recipients = new ArrayList<>();
            for (long user : service.activeRecipientIds(sender.userId, conversation)) {
                ClientConnection c = users.get(user);
                if (c != null) {
                    UdpService.Session s = udpSessions.get(c.id);
                    if (s != null && s.active) recipients.add(s);
                }
            }
            return recipients;
        } catch (Exception e) {
            return List.of();
        }
    }

    void presenceChanged(long user) {
        if (closed.get()) return;
        for (ClientConnection c : users.values()) {
            try {
                Map<String, Object> result =
                        service.execute(
                                c.userId, "PRESENCE_GET", Map.of("userIds", List.of(user)), null);
                if (result.get("items") instanceof List<?> list && !list.isEmpty())
                    c.send(
                            WireMessage.event(
                                    "PRESENCE_CHANGED",
                                    Map.of(
                                            "userId",
                                            user,
                                            "online",
                                            users.containsKey(user),
                                            "asOf",
                                            System.currentTimeMillis())));
            } catch (Exception ignored) {
            }
        }
    }

    private void monitor() {
        calls.expire();
        long now = System.nanoTime();
        for (ClientConnection c : connections.values()) {
            if (c.draining) {
                if (now - c.drainStarted > TimeUnit.SECONDS.toNanos(2)) c.close();
                continue;
            }
            if (c.userId == 0 && now - c.created > TimeUnit.SECONDS.toNanos(15)
                    || now - c.lastRead > TimeUnit.SECONDS.toNanos(45)) {
                c.close();
                continue;
            }
            if (c.userId != 0)
                try {
                    Map<String, Object> u = service.user(c.userId);
                    if (!"ACTIVE".equals(u.get("status"))
                            || ((Number) u.get("authVersion")).longValue() != c.authVersion) {
                        safeSend(
                                c,
                                WireMessage.event(
                                        "SESSION_REVOKED", Map.of("reason", "AUTH_CHANGED")),
                                Map.of());
                        revoke(c);
                        c.drainAndClose();
                    }
                } catch (Exception e) {
                    c.close();
                }
        }
    }

    void revoke(ClientConnection c) {
        long id;
        synchronized (users) {
            if (!c.revoked.compareAndSet(false, true)) return;
            id = c.userId;
            c.userId = 0;
            if (id != 0) users.remove(id, c);
        }
        UdpService.Session s = udpSessions.remove(c.id);
        if (s != null) s.active = false;
        c.transfers.clear();
        c.pumps.clear();
        c.postWatches.clear();
        if (id != 0) {
            calls.disconnected(c, id);
            media.disconnected(id, c.id);
            presenceChanged(id);
        }
    }

    static void safeSend(ClientConnection c, WireMessage message, Map<String, Object> details) {
        if (!details.isEmpty()) message.setPayload(details);
        try {
            c.send(message);
        } catch (IOException e) {
            c.close();
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try {
            if (listener != null) listener.close();
        } catch (IOException ignored) {
        }
        if (udp != null) udp.close();
        scheduler.shutdownNow();
        for (ClientConnection c : connections.values()) c.close();
        storage.shutdownNow();
        io.shutdownNow();
        try {
            storage.awaitTermination(5, TimeUnit.SECONDS);
            io.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        media.close();
        try {
            db.close();
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Database close failed", e);
        } finally {
            try {
                applicationLock.close();
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Application lock close failed", e);
            }
        }
    }

    void release(ClientConnection c) {
        connections.remove(c.id, c);
        permits.release();
    }

    public static void main(String[] args) throws Exception {
        Path configFile =
                Path.of(
                        args.length > 0 && !args[0].startsWith("--")
                                ? args[0]
                                : "server/config/social.properties");
        Config config = Config.load(configFile);
        Path logs = config.databasePath().toAbsolutePath().getParent().getParent().resolve("logs");
        Files.createDirectories(logs);
        FileHandler logFile =
                new FileHandler(
                        logs.resolve("social-%g.log").toString(), 10 * 1024 * 1024, 5, true);
        logFile.setEncoding("UTF-8");
        logFile.setFormatter(new SimpleFormatter());
        Logger.getLogger("").addHandler(logFile);
        try (SocialServer server = new SocialServer(config)) {
            if (Arrays.asList(args).contains("--create-admin")) {
                String password = System.getenv("SOCIAL_ADMIN_PASSWORD"),
                        username = System.getenv("SOCIAL_ADMIN_USERNAME");
                if (password == null || username == null)
                    throw new IllegalArgumentException(
                            "Set SOCIAL_ADMIN_USERNAME and SOCIAL_ADMIN_PASSWORD");
                Map<String, Object> u =
                        server.service.bootstrapAdmin(username, "Quản trị viên", password);
                LOG.info("Created admin id=" + u.get("id"));
                return;
            }
            if (!Arrays.asList(args).contains("--no-ui")) ServerMonitor.open(server, config);
            Runtime.getRuntime().addShutdownHook(new Thread(server::close, "social-shutdown"));
            server.start();
        } finally {
            Logger.getLogger("").removeHandler(logFile);
            logFile.close();
        }
    }
}
