package com.citeolivia.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Counts failed logins per e-mail address and per IP address (P3). After {@link #EMAIL_FREE}
 * failures for an address (or {@link #IP_FREE} for an IP) further attempts are refused for a growing
 * time: 1, 2, 4, 8, then 15 minutes. Counting does not depend on whether the account exists, so the
 * reaction reveals nothing about registered addresses. Keys are stored only as SHA-256 hashes and
 * forgotten after one day.
 */
@Component
public class LoginThrottle {

    static final int EMAIL_FREE = 5;
    static final int IP_FREE = 20;
    static final Duration MAX_BLOCK = Duration.ofMinutes(15);
    static final Duration RESET_AFTER = Duration.ofHours(1);

    private final JdbcClient jdbc;

    LoginThrottle(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Whether a login attempt for this address/IP is currently refused. */
    public boolean isBlocked(String email, String ip) {
        return jdbc.sql(
                        "SELECT EXISTS (SELECT 1 FROM login_failure WHERE throttle_key IN (:k) AND blocked_until > now())")
                .param("k", keys(email, ip))
                .query(Boolean.class)
                .single();
    }

    public void recordFailure(String email, String ip) {
        jdbc.sql("DELETE FROM login_failure WHERE last_failure < :old")
                .param("old", Timestamp.from(Instant.now().minus(Duration.ofDays(1))))
                .update();
        count(emailKey(email), EMAIL_FREE);
        if (ip != null && !ip.isBlank()) {
            count(ipKey(ip), IP_FREE);
        }
    }

    /** Successful login: the counter of the address starts again (the IP counter decays by time). */
    public void recordSuccess(String email) {
        forget(email);
    }

    /** Removes the counter of an address (successful login, new password, deleted account). */
    public void forget(String email) {
        jdbc.sql("DELETE FROM login_failure WHERE throttle_key = :k")
                .param("k", emailKey(email))
                .update();
    }

    private void count(String key, int free) {
        int failures = jdbc.sql("""
                        INSERT INTO login_failure (throttle_key, failures, last_failure) VALUES (:k, 1, now())
                        ON CONFLICT (throttle_key) DO UPDATE SET
                          failures = CASE WHEN login_failure.last_failure < :reset
                                               AND (login_failure.blocked_until IS NULL OR login_failure.blocked_until < now())
                                          THEN 1 ELSE login_failure.failures + 1 END,
                          last_failure = now()
                        RETURNING failures
                        """)
                .param("k", key)
                .param("reset", Timestamp.from(Instant.now().minus(RESET_AFTER)))
                .query(Integer.class)
                .single();
        if (failures >= free) {
            jdbc.sql("UPDATE login_failure SET blocked_until = :until WHERE throttle_key = :k")
                    .param("until", Timestamp.from(Instant.now().plus(blockFor(failures - free))))
                    .param("k", key)
                    .update();
        }
    }

    /** 0 -> 1 min, 1 -> 2 min, 2 -> 4 min, 3 -> 8 min, then 15 min. */
    static Duration blockFor(int excess) {
        Duration d = Duration.ofMinutes(1L << Math.min(excess, 4));
        return d.compareTo(MAX_BLOCK) > 0 ? MAX_BLOCK : d;
    }

    private static List<String> keys(String email, String ip) {
        List<String> keys = new ArrayList<>(List.of(emailKey(email)));
        if (ip != null && !ip.isBlank()) {
            keys.add(ipKey(ip));
        }
        return keys;
    }

    static String emailKey(String email) {
        return "email:" + sha256(email == null ? "" : email.strip().toLowerCase(Locale.ROOT));
    }

    static String ipKey(String ip) {
        return "ip:" + sha256(ip.strip());
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)))
                    .substring(0, 64);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
