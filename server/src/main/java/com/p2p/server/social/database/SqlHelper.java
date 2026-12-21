package com.p2p.server.social.database;

import com.p2p.server.social.SocialException;

import java.sql.*;
import java.util.*;

/** JDBC row mapping and parameter binding. The caller owns the connection. */
public final class SqlHelper {
    private SqlHelper() {}

    public static int update(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(sql)) {
            bind(s, args);
            return s.executeUpdate();
        }
    }

    public static void bind(PreparedStatement s, Object... args) throws SQLException {
        for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
    }

    public static List<Map<String, Object>> rows(Connection c, String sql, Object... args)
            throws SQLException {
        try (PreparedStatement s = c.prepareStatement(sql)) {
            bind(s, args);
            try (ResultSet r = s.executeQuery()) {
                List<Map<String, Object>> all = new ArrayList<>();
                while (r.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    for (int i = 1; i <= r.getMetaData().getColumnCount(); i++) {
                        String key = r.getMetaData().getColumnLabel(i);
                        StringBuilder camel = new StringBuilder();
                        boolean upper = false;
                        for (char ch : key.toCharArray()) {
                            if (ch == '_') {
                                upper = true;
                                continue;
                            }
                            camel.append(upper ? Character.toUpperCase(ch) : ch);
                            upper = false;
                        }
                        m.put(
                                camel.toString(),
                                r.getObject(i) instanceof Integer n
                                        ? n.longValue()
                                        : r.getObject(i));
                    }
                    all.add(m);
                }
                return all;
            }
        }
    }

    public static Map<String, Object> one(Connection c, String sql, Object... args)
            throws Exception {
        List<Map<String, Object>> list = rows(c, sql, args);
        if (list.isEmpty()) throw new SocialException("NOT_FOUND", "NOT FOUND");
        return list.get(0);
    }

    public static long lng(Map<String, Object> p, String k) {
        return ((Number) p.get(k)).longValue();
    }

    public static long insert(Connection c, String sql, Object... args) throws Exception {
        try (PreparedStatement statement =
                c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(statement, args);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("Missing generated ID");
                return keys.getLong(1);
            }
        }
    }
}
