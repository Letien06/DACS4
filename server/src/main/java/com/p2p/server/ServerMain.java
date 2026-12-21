package com.p2p.server;

import com.p2p.common.social.*;
import com.p2p.server.config.ServerConfig;
import com.p2p.server.network.SocialServer;
import com.p2p.server.ui.ServerMonitor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.logging.FileHandler;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

public final class ServerMain {
    private ServerMain() {}

    private static final Logger LOG = Logger.getLogger(SocialServer.class.getName());

    public static void main(String[] args) throws Exception {
        Path configFile =
                Path.of(
                        args.length > 0 && !args[0].startsWith("--")
                                ? args[0]
                                : "server/config/social.properties");
        ServerConfig config = ServerConfig.load(configFile);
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
                        server.service().bootstrapAdmin(username, "Quản trị viên", password);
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
