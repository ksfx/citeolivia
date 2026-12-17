package com.citeolivia.user;

import java.time.Duration;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Forgot password" by e-mail (P8): a one-time link, valid for one hour. The answer is always the
 * same, whether the address exists or not. At most {@link #MAX_PER_HOUR} mails per address and hour.
 */
@Service
public class PasswordResetService {

    static final Duration VALIDITY = Duration.ofHours(1);
    static final int MAX_PER_HOUR = 3;

    private final JdbcClient jdbc;
    private final ResetTokens tokens;
    private final Mailer mailer;

    PasswordResetService(JdbcClient jdbc, ResetTokens tokens, Mailer mailer) {
        this.jdbc = jdbc;
        this.tokens = tokens;
        this.mailer = mailer;
    }

    public boolean isAvailable() {
        return mailer.isEnabled();
    }

    /** @param linkPrefix e.g. "https://www.citeolivia.com/reset-password/" */
    @Transactional
    public void requestReset(String email, String linkPrefix) {
        if (!isAvailable()) {
            return;
        }
        String normalized = UserService.normalizeEmail(email);
        Optional<Long> userId = jdbc.sql("SELECT id FROM app_user WHERE email = :e AND enabled")
                .param("e", normalized)
                .query(Long.class)
                .optional();
        if (userId.isEmpty()) {
            return;
        }
        long recent = jdbc.sql("""
                        SELECT count(*) FROM password_reset_token
                        WHERE user_id = :u AND purpose = 'FORGOT' AND created_at > now() - interval '1 hour'
                        """).param("u", userId.get()).query(Long.class).single();
        if (recent >= MAX_PER_HOUR) {
            return;
        }
        String token = tokens.create(userId.get(), ResetTokens.Purpose.FORGOT, VALIDITY);
        mailer.send(normalized, "Neues Passwort für CiteOlivia", """
                Hallo,

                für dein CiteOlivia-Konto wurde ein neues Passwort angefordert. Über diesen Link legst du es fest:

                %s

                Der Link ist eine Stunde gültig und funktioniert nur einmal.

                Hast du das nicht angefordert? Dann ignoriere diese E-Mail – dein bisheriges Passwort bleibt gültig.""".formatted(linkPrefix + token));
    }
}
