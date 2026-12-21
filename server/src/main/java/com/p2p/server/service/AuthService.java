package com.p2p.server.service;

import static com.p2p.server.database.SqlHelper.*;
import static com.p2p.server.service.AccessPolicy.*;
import static com.p2p.server.service.RequestFields.*;

import com.p2p.server.database.SocialDatabase;
import com.p2p.server.repository.UserRepository;
import com.p2p.server.security.Passwords;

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
                                UserRepository.create(
                                        c,
                                        username,
                                        username.toLowerCase(Locale.ROOT),
                                        hash,
                                        salt,
                                        Passwords.ITERATIONS,
                                        now());
                        UserRepository.createProfile(c, id, display, now());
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
                db.read(c -> UserRepository.findByUsername(c, username.toLowerCase(Locale.ROOT)));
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
                    UserRepository.recordLogin(c, now(), id);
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
                            return UserRepository.credentials(c, actor);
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
                    UserRepository.changePassword(c, salt, hash, actor);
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
                    UserRepository.grantAdmin(c, id);
                    return null;
                });
        return user(id);
    }
}
