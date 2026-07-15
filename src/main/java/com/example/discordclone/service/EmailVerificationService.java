package com.example.discordclone.service;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class EmailVerificationService {

    private static final long CODE_TTL_SECONDS = 15 * 60; // код действует 15 минут
    private final SecureRandom random = new SecureRandom();

    public static class PendingRegistration {
        public final String username;
        public final String email;
        public final String passwordHash;
        public final String code;
        public final Instant expiresAt;

        public PendingRegistration(String username, String email, String passwordHash, String code, Instant expiresAt) {
            this.username = username;
            this.email = email;
            this.passwordHash = passwordHash;
            this.code = code;
            this.expiresAt = expiresAt;
        }
    }

    public static class PendingEmailChange {
        public final Long userId;
        public final String newEmail;
        public final String code;
        public final Instant expiresAt;

        public PendingEmailChange(Long userId, String newEmail, String code, Instant expiresAt) {
            this.userId = userId;
            this.newEmail = newEmail;
            this.code = code;
            this.expiresAt = expiresAt;
        }
    }

    // ключ — email
    private final Map<String, PendingRegistration> pendingRegistrations = new ConcurrentHashMap<>();
    // ключ — userId
    private final Map<Long, PendingEmailChange> pendingEmailChanges = new ConcurrentHashMap<>();

    public String generateCode() {
        int code = 100000 + random.nextInt(900000);
        return String.valueOf(code);
    }

    public void putPendingRegistration(String email, String username, String passwordHash, String code) {
        pendingRegistrations.put(email, new PendingRegistration(username, email, passwordHash, code, Instant.now().plusSeconds(CODE_TTL_SECONDS)));
    }

    public PendingRegistration getPendingRegistration(String email) {
        PendingRegistration reg = pendingRegistrations.get(email);
        if (reg == null || reg.expiresAt.isBefore(Instant.now())) return null;
        return reg;
    }

    public void removePendingRegistration(String email) {
        pendingRegistrations.remove(email);
    }

    public void putPendingEmailChange(Long userId, String newEmail, String code) {
        pendingEmailChanges.put(userId, new PendingEmailChange(userId, newEmail, code, Instant.now().plusSeconds(CODE_TTL_SECONDS)));
    }

    public PendingEmailChange getPendingEmailChange(Long userId) {
        PendingEmailChange change = pendingEmailChanges.get(userId);
        if (change == null || change.expiresAt.isBefore(Instant.now())) return null;
        return change;
    }

    public void removePendingEmailChange(Long userId) {
        pendingEmailChanges.remove(userId);
    }
}
