package com.p2p.server.config;

import com.p2p.common.social.*;
import com.p2p.server.database.MySqlSettings;
import com.p2p.server.database.SocialDatabase;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;

public record ServerConfig(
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
    public ServerConfig(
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
    public ServerConfig(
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

    public static ServerConfig load(Path file) throws Exception {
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
        return new ServerConfig(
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
