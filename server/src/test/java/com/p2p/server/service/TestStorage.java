package com.p2p.server.service;

import com.p2p.server.database.MySqlSettings;
import com.p2p.server.database.SocialDatabase;

import java.nio.file.Path;
import java.util.ArrayList;

/** Each JUnit temp directory represents a new fixture. Reopens within the same test retain data. */
final class TestStorage {
    private static Path currentFixture;

    static SocialDatabase open(Path path) throws Exception {
        var mysql = settings(path);
        return mysql == null ? new SocialDatabase(path) : new SocialDatabase(mysql);
    }

    static synchronized MySqlSettings settings(Path path) throws Exception {
        String clientFile = System.getenv("SAFECHAT_TEST_CLIENT");
        if (clientFile == null) return null;
        var mysql = new MySqlSettings(Path.of(clientFile));
        if (!path.equals(currentFixture)) {
            try (var connection = mysql.connect(false); var sql = connection.createStatement()) {
                if (!connection.getCatalog().matches("safechat_qa_[0-9a-f]{32}"))
                    throw new IllegalArgumentException("Use a temporary SafeChat test schema");
                var tables = new ArrayList<String>();
                try (var rows = sql.executeQuery("SHOW TABLES")) {
                    while (rows.next()) tables.add(rows.getString(1));
                }
                sql.execute("SET FOREIGN_KEY_CHECKS=0");
                for (String table : tables) {
                    if (!table.matches("[a-z_]+")) throw new IllegalStateException("Unexpected test table");
                    if (!table.equals("schema_migrations")) sql.execute("TRUNCATE TABLE " + table);
                }
            }
            currentFixture = path;
        }
        return mysql;
    }
}
