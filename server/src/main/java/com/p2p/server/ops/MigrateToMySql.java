package com.p2p.server.ops;

import com.p2p.server.config.ServerConfig;
import com.p2p.server.service.MediaService;

import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Offline import. Schema versions belong to the destination, all application values are compared before commit. */
public final class MigrateToMySql {
    private static final List<String> TABLES = List.of(
            "users", "profiles", "relationships", "blocks",
            "conversations", "conversation_members", "group_invites", "messages", "media",
            "media_bindings", "file_transfers", "reports", "notifications", "audit_logs",
            "idempotency_records", "outbox_events", "image_moderations");

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected <social.properties> <source.db>");
        var config = ServerConfig.load(Path.of(args[0]));
        if (config.mysql() == null) throw new IllegalArgumentException("MySQL target required");
        Path source = Path.of(args[1]).toRealPath();
        try (var lock = ApplicationLock.acquire(config.databasePath().getParent());
             var sqlite = DriverManager.getConnection("jdbc:sqlite:" + source.toUri() + "?mode=ro");
             var mysql = config.openDatabase()) {
            sqlite.setAutoCommit(false);
            BackupTool.validateDatabase(sqlite);
            verifyMedia(sqlite, config.storageRoot().toRealPath());
            int total = mysql.write(target -> {
                int count = 0;
                for (String table : TABLES) {
                    try (var statement = target.createStatement();
                         var rows = statement.executeQuery("SELECT 1 FROM " + table + " LIMIT 1")) {
                        if (rows.next()) throw new SQLException("Destination must be empty: " + table);
                    }
                    int copied = copy(sqlite, target, table);
                    System.out.println(table + " verified: " + copied);
                    count += copied;
                }
                return count;
            });
            System.out.println("Committed and verified " + total + " records in " + config.databaseLabel());
        }
    }

    static void verifyMedia(Connection db, Path root) throws Exception {
        try (var statement = db.createStatement();
             var rows = statement.executeQuery("SELECT storage_key, actual_size, sha256 FROM media WHERE state IN ('READY','ATTACHED')")) {
            while (rows.next()) {
                Path path = BackupTool.safe(root, rows.getString(1));
                BackupTool.requireFile(path);
                if (Files.size(path) != rows.getLong(2) || !MediaService.checksum(path).equals(rows.getString(3)))
                    throw new SQLException("Stored media integrity failed");
            }
        }
    }

    private static int copy(Connection source, Connection target, String table) throws SQLException {
        var columns = new ArrayList<String>();
        var keys = new TreeMap<Integer,String>();
        try (var statement = source.createStatement();
             var meta = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (meta.next()) {
                String name = meta.getString("name");
                if (!name.matches("[a-z0-9_]+")) throw new SQLException("Unexpected column name");
                // Earlier imports can have unused columns that are absent in the destination.
                if (table.equals("notifications") && Set.of("post_id", "comment_id").contains(name)
                        || table.equals("media_bindings") && Set.of("post_id", "slot").contains(name)) continue;
                String quoted = "`" + name + "`";
                columns.add(quoted);
                if (meta.getInt("pk") != 0) keys.put(meta.getInt("pk"), quoted);
            }
        }
        if (columns.isEmpty() && table.equals("image_moderations")) return 0;
        if (keys.isEmpty()) throw new SQLException("Expected primary key: " + table);
        String names = String.join(",", columns);
        String select = "SELECT " + names + " FROM " + table + " ORDER BY " + String.join(",", keys.values());
        String parameters = String.join(",", Collections.nCopies(columns.size(), "?"));
        int count = 0;
        try (var query = source.createStatement(); var rows = query.executeQuery(select);
             var insert = target.prepareStatement("INSERT INTO " + table + "(" + names + ") VALUES(" + parameters + ")")) {
            while (rows.next()) {
                for (int i = 1; i <= columns.size(); i++) insert.setObject(i, rows.getObject(i));
                insert.addBatch();
                if (++count % 250 == 0) insert.executeBatch();
            }
            if (count % 250 != 0) insert.executeBatch();
        }
        try (var a = source.createStatement(); var b = target.createStatement();
             var expected = a.executeQuery(select); var actual = b.executeQuery(select)) {
            while (expected.next()) {
                if (!actual.next()) throw new SQLException("Missing row in " + table);
                for (int i = 1; i <= columns.size(); i++) {
                    Object before = expected.getObject(i), after = actual.getObject(i);
                    if (before instanceof Number && after instanceof Number) {
                        if (new java.math.BigDecimal(before.toString()).compareTo(new java.math.BigDecimal(after.toString())) == 0) continue;
                    }
                    if (!Objects.equals(before, after)) throw new SQLException("Mismatch in " + table + "." + columns.get(i-1));
                }
            }
            if (actual.next()) throw new SQLException("Extra row in " + table);
        }
        return count;
    }
}
