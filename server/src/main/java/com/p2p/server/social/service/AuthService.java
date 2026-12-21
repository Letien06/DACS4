package com.p2p.server.social.service;

import static com.p2p.server.social.database.SqlHelper.*;
import static com.p2p.server.social.service.AccessPolicy.*;
import static com.p2p.server.social.service.RequestFields.*;

import com.p2p.server.social.Passwords;
import com.p2p.server.social.SocialDatabase;

import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

/** Account registration, login and password changes. */
public final class AuthService {
    private final ServiceContext ctx;
    private final SocialDatabase db;

    public AuthService(ServiceContext ctx, SocialDatabase db) {
        this.ctx = ctx;
        this.db = db;
    }

    public Map<String, Object> user(long id) throws Exception {
        return db.read(c -> current(c, id));
    }

    public Map<String, Object> register(Map<String, Object> p) throws Exception {
        fields(p, "username,displayName,password");
        String username = text(p, "username", 32, false);
        if (!username.matches("[a-zA-Z0-9_.]{3,32}")) throw error("INVALID_REQUEST");
        String display = text(p, "displayName", 60, false),
                pw = password(p, "password"),
                salt = Passwords.salt(),
                hash = Passwords.hash(pw, salt, Passwords.ITERATIONS);
        return db.write(
                c -> {
                    try {
                        long id =
                                insert(
                                        c,
                                        "INSERT INTO users(username,username_key,password_hash,salt,hash_algorithm,hash_iterations,created_at) VALUES(?,?,?,?,?,?,?)",
                                        username,
                                        username.toLowerCase(Locale.ROOT),
                                        hash,
                                        salt,
                                        "PBKDF2WithHmacSHA256",
                                        Passwords.ITERATIONS,
                                        now());
                        update(
                                c,
                                "INSERT INTO profiles(user_id,display_name,updated_at) VALUES(?,?,?)",
                                id,
                                display,
                                now());
                        return map("userId", id);
                    } catch (SQLException e) {
                        if (e.getMessage().contains("username_key")) throw error("USERNAME_TAKEN");
                        throw e;
                    }
                });
    }

    public Map<String, Object> login(Map<String, Object> p) throws Exception {
        fields(p, "username,password");
        String username = text(p, "username", 32, false);
        Object raw = p.get("password");
        if (!(raw instanceof String password)
                || password.length() > 128
                || password.getBytes(StandardCharsets.UTF_8).length > 512)
            throw error("INVALID_CREDENTIALS");
        List<Map<String, Object>> users =
                db.read(
                        c ->
                                rows(
                                        c,
                                        "SELECT * FROM users WHERE username_key=?",
                                        username.toLowerCase(Locale.ROOT)));
        if (users.isEmpty()) {
            Passwords.hash(password, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", Passwords.ITERATIONS);
            throw error("INVALID_CREDENTIALS");
        }
        Map<String, Object> snapshot = users.get(0);
        if (!Passwords.verify(
                password,
                (String) snapshot.get("salt"),
                ((Number) snapshot.get("hashIterations")).intValue(),
                (String) snapshot.get("passwordHash"))) throw error("INVALID_CREDENTIALS");
        return db.write(
                c -> {
                    long id = lng(snapshot, "id");
                    Map<String, Object> current = current(c, id);
                    if (lng(current, "authVersion") != lng(snapshot, "authVersion"))
                        throw error("INVALID_CREDENTIALS");
                    active(c, id);
                    update(c, "UPDATE users SET last_login_at=? WHERE id=?", now(), id);
                    return current;
                });
    }

    public Map<String, Object> changePassword(long actor, Map<String, Object> p) throws Exception {
        fields(p, "currentPassword,newPassword");
        String old = password(p, "currentPassword"), next = password(p, "newPassword");
        Map<String, Object> snapshot =
                db.read(
                        c -> {
                            active(c, actor);
                            return one(c, "SELECT * FROM users WHERE id=?", actor);
                        });
        if (!Passwords.verify(
                old,
                (String) snapshot.get("salt"),
                ((Number) snapshot.get("hashIterations")).intValue(),
                (String) snapshot.get("passwordHash"))) throw error("INVALID_CREDENTIALS");
        String salt = Passwords.salt(), hash = Passwords.hash(next, salt, Passwords.ITERATIONS);
        return db.write(
                c -> {
                    active(c, actor);
                    Map<String, Object> current = current(c, actor);
                    if (lng(current, "authVersion") != lng(snapshot, "authVersion"))
                        throw error("INVALID_CREDENTIALS");
                    update(
                            c,
                            "UPDATE users SET salt=?,password_hash=?,auth_version=auth_version+1 WHERE id=?",
                            salt,
                            hash,
                            actor);
                    long version = lng(snapshot, "authVersion") + 1;
                    ctx.event(c, "SESSION_REVOKED", "USER", actor, version, List.of(actor));
                    return map("authVersion", version);
                });
    }

    public Map<String, Object> bootstrapAdmin(String username, String displayName, String password)
            throws Exception {
        Map<String, Object> r =
                register(
                        map(
                                "username",
                                username,
                                "displayName",
                                displayName,
                                "password",
                                password));
        long id = lng(r, "userId");
        db.write(
                c -> {
                    update(c, "UPDATE users SET role='ADMIN' WHERE id=?", id);
                    return null;
                });
        return user(id);
    }
}
