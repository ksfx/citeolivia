package com.citeolivia.user;

import com.citeolivia.security.ProjectAccess;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Support functions for administrators (permission {@code users:manage}). */
@Service
public class UserAdminService {

    public static final Duration ADMIN_RESET_VALIDITY = Duration.ofHours(24);

    private static final Logger log = LoggerFactory.getLogger(UserAdminService.class);

    private final JdbcClient jdbc;
    private final ResetTokens tokens;
    private final Sessions sessions;

    UserAdminService(JdbcClient jdbc, ResetTokens tokens, Sessions sessions) {
        this.jdbc = jdbc;
        this.tokens = tokens;
        this.sessions = sessions;
    }

    /**
     * Creates a one-time link token to set a new password (24 h, once). The admin hands it over
     * personally until e-mail is available. Earlier links of the user become invalid.
     */
    @PreAuthorize("hasAuthority('users:manage')")
    @Transactional
    public String createResetToken(Long userId) {
        requireUser(userId);
        log.info("Admin {} created a password reset link for user {}", ProjectAccess.currentUserId(), userId);
        return tokens.create(userId, ResetTokens.Purpose.ADMIN, ADMIN_RESET_VALIDITY);
    }

    /** Free access without trial end (P9), e.g. for pilot participants or partners. */
    @PreAuthorize("hasAuthority('users:manage')")
    @Transactional
    public void setBillingExempt(Long userId, boolean exempt) {
        requireUser(userId);
        jdbc.sql("UPDATE app_user SET billing_exempt = :e WHERE id = :id")
                .param("e", exempt)
                .param("id", userId)
                .update();
        log.info("Admin {} set free access of user {} to {}", ProjectAccess.currentUserId(), userId, exempt);
    }

    /** Locks or unlocks a user. Locking ends all sessions and invalidates reset links. */
    @PreAuthorize("hasAuthority('users:manage')")
    @Transactional
    public void setEnabled(Long userId, boolean enabled) {
        if (!enabled && userId.equals(ProjectAccess.currentUserId())) {
            throw new AccountException("Du kannst dich nicht selbst sperren.");
        }
        String email = requireUser(userId);
        jdbc.sql("UPDATE app_user SET enabled = :e WHERE id = :id")
                .param("e", enabled)
                .param("id", userId)
                .update();
        if (!enabled) {
            sessions.endAll(email, null);
            jdbc.sql("UPDATE password_reset_token SET used_at = now() WHERE user_id = :u AND used_at IS NULL")
                    .param("u", userId)
                    .update();
        }
        log.info("Admin {} {} user {}", ProjectAccess.currentUserId(), enabled ? "unlocked" : "locked", userId);
    }

    private String requireUser(Long userId) {
        return jdbc.sql("SELECT email FROM app_user WHERE id = :id")
                .param("id", userId)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new AccountException("Benutzer nicht gefunden."));
    }
}
