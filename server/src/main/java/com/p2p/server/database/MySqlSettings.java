package com.p2p.server.database;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

/** Server-only connection settings. The local MySQL client and Java share the same defaults file. */
public final class MySqlSettings {
    private final String address;
    private final String user;
    private final String password;

    public MySqlSettings(Path clientFile) throws IOException {
        Properties values = new Properties();
        try (var input = Files.newBufferedReader(clientFile)) {
            values.load(input);
        }
        String host = required(values, "host");
        int port = Integer.parseInt(required(values, "port"));
        String name = required(values, "database");
        if (!host.matches("[A-Za-z0-9_.-]+") || port < 1 || port > 65535 || !name.matches("[a-zA-Z0-9_]+")) {
            throw new IOException("Invalid MySQL host, port or database");
        }
        address = host + ":" + port + "/" + name;
        user = required(values, "user");
        password = required(values, "password");
    }

    private static String required(Properties values, String key) throws IOException {
        String value = values.getProperty(key);
        if (value == null || value.isBlank()) throw new IOException("Missing MySQL setting: " + key);
        return value;
    }

    public Connection connect(boolean reader) throws SQLException {
        String url = "jdbc:mysql://" + address
                + "?connectTimeout=5000&socketTimeout=60000&characterEncoding=UTF-8&rewriteBatchedStatements=true"
                + "&connectionTimeZone=UTC&sslMode=REQUIRED";
        Connection connection = DriverManager.getConnection(url, user, password);
        try {
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setReadOnly(reader);
            return connection;
        } catch (SQLException failure) {
            connection.close();
            throw failure;
        }
    }

    @Override public String toString() { return "MySQL " + address; }
}
