package com.citeolivia.user;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** One-time password reset tokens (random 256 bit, only the SHA-256 hash is stored). */
@Component
class ResetTokens {

    enum Purpose {
        ADMIN,
        FORGOT
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;

    ResetTokens(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Creates a token; earlier unused tokens of the user become invalid. */
    String create(long userId, Purpose purpose, Duration validity) {
        jdbc.sql("UPDATE password_reset_token SET used_at = now() WHERE user_id = :u AND used_at IS NULL")
                .param("u", userId)
                .update();
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.sql("""
                        INSERT INTO password_reset_token (user_id, token_hash, purpose, expires_at)
                        VALUES (:u, :h, :p, :e)
                        """)
                .param("u", userId)
                .param("h", hash(token))
                .param("p", purpose.name())
                .param("e", Timestamp.from(Instant.now().plus(validity)))
                .update();
        return token;
    }

    /** User id of a valid (unused, not expired) token. */
    Optional<Long> userOf(String token) {
        if (token == null || token.length() < 20 || token.length() > 100) {
            return Optional.empty();
        }
        return jdbc.sql("""
                        SELECT t.user_id FROM password_reset_token t JOIN app_user u ON u.id = t.user_id
                        WHERE t.token_hash = :h AND t.used_at IS NULL AND t.expires_at > now() AND u.enabled
                        """).param("h", hash(token)).query(Long.class).optional();
    }

    /** Marks the token as used; false if it was not valid (any more). */
    boolean consume(String token) {
        return jdbc.sql("""
                                UPDATE password_reset_token SET used_at = now()
                                WHERE token_hash = :h AND used_at IS NULL AND expires_at > now()
                                """).param("h", hash(token)).update() == 1;
    }

    static String hash(String token) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
