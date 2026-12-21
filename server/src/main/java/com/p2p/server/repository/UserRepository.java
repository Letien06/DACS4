package com.p2p.server.repository;

import static com.p2p.server.database.SqlHelper.*;

import java.sql.*;
import java.util.*;

/** Uses the caller's transaction. This class never commits or closes the connection. */
public final class UserRepository {
    private UserRepository() {}

    public static long create(
            Connection c,
            String username,
            String normalizedName,
            String hash,
            String salt,
            int iterations,
            long createdAt)
            throws Exception {
        return insert(
                c,
                "INSERT INTO users(username,username_key,password_hash,salt,hash_algorithm,hash_iterations,created_at) VALUES(?,?,?,?,?,?,?)",
                username,
                normalizedName,
                hash,
                salt,
                "PBKDF2WithHmacSHA256",
                iterations,
                createdAt);
    }

    public static int createProfile(Connection c, long userId, String displayName, long updatedAt)
            throws SQLException {
        return update(
                c,
                "INSERT INTO profiles(user_id,display_name,updated_at) VALUES(?,?,?)",
                userId,
                displayName,
                updatedAt);
    }

    public static List<Map<String, Object>> findByUsername(Connection c, String normalizedName)
            throws SQLException {
        return rows(c, "SELECT * FROM users WHERE username_key=?", normalizedName);
    }

    public static int recordLogin(Connection c, long timestamp, long userId) throws SQLException {
        return update(c, "UPDATE users SET last_login_at=? WHERE id=?", timestamp, userId);
    }

    public static Map<String, Object> credentials(Connection c, long userId) throws Exception {
        return one(c, "SELECT * FROM users WHERE id=?", userId);
    }

    public static int changePassword(Connection c, String salt, String hash, long userId)
            throws SQLException {
        return update(
                c,
                "UPDATE users SET salt=?,password_hash=?,auth_version=auth_version+1 WHERE id=?",
                salt,
                hash,
                userId);
    }

    public static int grantAdmin(Connection c, long userId) throws SQLException {
        return update(c, "UPDATE users SET role='ADMIN' WHERE id=?", userId);
    }

    public static Map<String, Object> requireExists(Connection c, long userId) throws Exception {
        return one(c, "SELECT id FROM users WHERE id=?", userId);
    }

    public static int updateProfile(
            Connection c, String displayName, String bio, long timestamp, long userId)
            throws SQLException {
        return update(
                c,
                "UPDATE profiles SET display_name=?,bio=?,version=version+1,updated_at=? WHERE user_id=?",
                displayName,
                bio,
                timestamp,
                userId);
    }

    public static List<Map<String, Object>> avatar(Connection c, long userId) throws SQLException {
        return rows(c, "SELECT media_id FROM media_bindings WHERE avatar_user_id=?", userId);
    }

    public static int clearAvatar(Connection c, long userId) throws SQLException {
        return update(c, "DELETE FROM media_bindings WHERE avatar_user_id=?", userId);
    }

    public static int retireAvatar(Connection c, long timestamp, Object mediaId)
            throws SQLException {
        return update(
                c, "UPDATE media SET state='RETIRED',retired_at=? WHERE id=?", timestamp, mediaId);
    }

    public static int bumpProfile(Connection c, long timestamp, long userId) throws SQLException {
        return update(
                c,
                "UPDATE profiles SET version=version+1,updated_at=? WHERE user_id=?",
                timestamp,
                userId);
    }

    public static final String SEARCH =
            "SELECT u.id,u.username,p.display_name FROM users u JOIN profiles p ON p.user_id=u.id WHERE u.status='ACTIVE' AND(u.username LIKE ? ESCAPE '!' OR p.display_name LIKE ? ESCAPE '!') AND NOT EXISTS(SELECT 1 FROM blocks b WHERE(b.blocker_id=? AND b.blocked_id=u.id) OR(b.blocked_id=? AND b.blocker_id=u.id)) AND u.id<? ORDER BY u.id DESC";

    public static Map<String, Object> current(Connection c, long userId) throws Exception {
        return one(
                c,
                "SELECT u.id,u.username,p.display_name,p.bio,p.version,u.role,u.status,u.auth_version,u.relationships_version,(SELECT media_id FROM media_bindings WHERE avatar_user_id=u.id) AS avatar_media_id FROM users u JOIN profiles p ON p.user_id=u.id WHERE u.id=?",
                userId);
    }

    public static List<Map<String, Object>> activeUsers(Connection c) throws SQLException {
        return rows(c, "SELECT id FROM users WHERE status='ACTIVE'");
    }
}
