package com.redhope.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Token primitive. Callers must perform the protected change in the same transaction as consume. */
@Service
public class AccountActionTokenService {
    public enum Purpose { PASSWORD_SETUP, PASSWORD_RESET, EMAIL_RECOVERY }
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public AccountActionTokenService(JdbcTemplate jdbc) { this(jdbc, Clock.systemUTC()); }
    AccountActionTokenService(JdbcTemplate jdbc, Clock clock) { this.jdbc = jdbc; this.clock = clock; }

    @Transactional(propagation = Propagation.MANDATORY)
    public String issue(long userId, Purpose purpose, Duration lifetime) {
        if (userId <= 0 || purpose == null || lifetime == null || lifetime.isZero() || lifetime.isNegative()) {
            throw new IllegalArgumentException("Invalid token request");
        }
        if (purpose == Purpose.EMAIL_RECOVERY && !Duration.ofMinutes(5).equals(lifetime)) {
            throw new IllegalArgumentException("Recovery tokens must expire after five minutes");
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        LocalDateTime expires = LocalDateTime.ofInstant(clock.instant().plus(lifetime), ZoneOffset.UTC);
        jdbc.update("INSERT INTO account_action_tokens (token_hash, user_id, purpose, expires_at) VALUES (?, ?, ?, ?)",
                hash(token), userId, purpose.name(), expires);
        return token;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean consume(String token, long userId, Purpose purpose) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}") || userId <= 0 || purpose == null) return false;
        Instant now = clock.instant();
        LocalDateTime utcNow = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        return jdbc.update("UPDATE account_action_tokens SET consumed_at = ? WHERE token_hash = ? AND user_id = ? AND purpose = ? AND consumed_at IS NULL AND expires_at > ?",
                utcNow, hash(token), userId, purpose.name(), utcNow) == 1;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void invalidatePasswordTokens(long userId) {
        jdbc.update("UPDATE account_action_tokens SET consumed_at = ? WHERE user_id = ? AND purpose IN ('PASSWORD_RESET', 'PASSWORD_SETUP') AND consumed_at IS NULL",
                LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC), userId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void invalidateRecoveryTokens(long userId) {
        jdbc.update("UPDATE account_action_tokens SET consumed_at = ? WHERE user_id = ? AND purpose = 'EMAIL_RECOVERY' AND consumed_at IS NULL",
                LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC), userId);
    }

    public static String hash(String token) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
