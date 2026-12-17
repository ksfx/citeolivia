package com.citeolivia.user;

import com.citeolivia.security.LoginThrottle;
import com.citeolivia.security.PasswordHasher;
import com.citeolivia.security.ProjectAccess;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Self-service for the current user: profile, password, e-mail, account deletion – and setting a new
 * password with a one-time link. All methods act on the authenticated user only (no user id from the
 * client).
 */
@Service
public class AccountService {

    public static final int MIN_PASSWORD = 12;
    public static final int MAX_PASSWORD = 128;

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    private final JdbcClient jdbc;
    private final PasswordHasher passwordHasher;
    private final Sessions sessions;
    private final ResetTokens tokens;
    private final LoginThrottle throttle;
    private final Mailer mailer;

    AccountService(
            JdbcClient jdbc,
            PasswordHasher passwordHasher,
            Sessions sessions,
            ResetTokens tokens,
            LoginThrottle throttle,
            Mailer mailer) {
        this.jdbc = jdbc;
        this.passwordHasher = passwordHasher;
        this.sessions = sessions;
        this.tokens = tokens;
        this.throttle = throttle;
        this.mailer = mailer;
    }

    /** What the account page shows. */
    public record Profile(String email, String displayName, Instant createdAt, boolean metricsOptOut) {}

    /** A project that prevents deleting the account: the user is its only owner and it has other members. */
    public record Blocker(Long projectId, String projectName, long otherMembers) {}

    @PreAuthorize("isAuthenticated()")
    @Transactional(readOnly = true)
    public Profile profile() {
        return jdbc.sql("SELECT email, display_name, created_at, metrics_opt_out FROM app_user WHERE id = :id")
                .param("id", me())
                .query((rs, n) -> new Profile(
                        rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getBoolean(4)))
                .single();
    }

    /**
     * Objection to the usage statistics (P7, Art. 21 GDPR): no further events, existing ones of the user
     * are deleted. Can be switched back on.
     */
    @PreAuthorize("isAuthenticated()")
    @Transactional
    public void setMetricsOptOut(boolean optOut) {
        long id = me();
        jdbc.sql("UPDATE app_user SET metrics_opt_out = :o WHERE id = :id")
                .param("o", optOut)
                .param("id", id)
                .update();
        if (optOut) {
            jdbc.sql("DELETE FROM usage_event WHERE user_id = :id")
                    .param("id", id)
                    .update();
        }
    }

    @PreAuthorize("isAuthenticated()")
    @Transactional
    public void changeDisplayName(String displayName) {
        String name = displayName == null ? "" : displayName.strip();
        if (name.isEmpty() || name.length() > 100) {
            throw new AccountException("Der Name muss 1 bis 100 Zeichen lang sein.");
        }
        jdbc.sql("UPDATE app_user SET display_name = :n WHERE id = :id")
                .param("n", name)
                .param("id", me())
                .update();
    }

    /** Changes the password; all other sessions of the user end, the current one stays. */
    @PreAuthorize("isAuthenticated()")
    @Transactional
    public void changePassword(String currentPassword, String newPassword, String currentSessionId) {
        Account a = account(me());
        requirePassword(a, currentPassword);
        validateNewPassword(newPassword);
        setPassword(a.id(), newPassword);
        sessions.endAll(a.email(), currentSessionId);
        mailer.send(a.email(), "Dein CiteOlivia-Passwort wurde geändert", PASSWORD_CHANGED);
    }

    /** Changes the e-mail address (login name). All sessions end – the user logs in with the new address. */
    @PreAuthorize("isAuthenticated()")
    @Transactional
    public void changeEmail(String password, String newEmail) {
        Account a = account(me());
        requirePassword(a, password);
        String email = UserService.normalizeEmail(newEmail);
        if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") || email.length() > 320) {
            throw new AccountException("Bitte eine gültige E-Mail-Adresse angeben.");
        }
        if (email.equals(a.email())) {
            return;
        }
        boolean taken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM app_user WHERE email = :e)")
                .param("e", email)
                .query(Boolean.class)
                .single();
        if (taken) {
            throw new AccountException("Diese E-Mail-Adresse ist bereits registriert.");
        }
        jdbc.sql("UPDATE app_user SET email = :e WHERE id = :id")
                .param("e", email)
                .param("id", a.id())
                .update();
        sessions.endAll(a.email(), null);
        String notice = """
                Hallo,

                die Login-Adresse deines CiteOlivia-Kontos wurde von %s auf %s geändert.

                Warst du das nicht? Antworte bitte sofort auf diese E-Mail.""".formatted(a.email(), email);
        mailer.send(a.email(), "Deine CiteOlivia-Adresse wurde geändert", notice);
        mailer.send(email, "Deine CiteOlivia-Adresse wurde geändert", notice);
    }

    /** Projects that must be handed over or deleted before the account can be deleted. */
    @PreAuthorize("isAuthenticated()")
    @Transactional(readOnly = true)
    public List<Blocker> deletionBlockers() {
        return blockers(me());
    }

    /**
     * Deletes the account of the current user (after password confirmation):
     *
     * <ul>
     *   <li>projects where the user is the only member are deleted with all content
     *   <li>in all other projects the membership ends; the user's private knowledge items and private
     *       PDFs are deleted, shared content stays with the project (author reference removed)
     *   <li>all sessions end, reset links and the login counter are removed
     * </ul>
     *
     * Not possible while the user is the only owner of a project with other members, or the only admin.
     */
    @PreAuthorize("isAuthenticated()")
    @Transactional
    public void deleteAccount(String password) {
        long id = me();
        Account a = account(id);
        requirePassword(a, password);
        // lock the user row: no concurrent membership changes
        jdbc.sql("SELECT id FROM app_user WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(Long.class)
                .single();
        if (!blockers(id).isEmpty()) {
            throw new AccountException(
                    "Du bist einziger Eigentümer von Projekten mit weiteren Mitgliedern. Übertrage dort zuerst die"
                            + " Eigentümerschaft oder lösche das Projekt.");
        }
        boolean onlyAdmin = jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM user_role ur JOIN role r ON r.id = ur.role_id
                                       WHERE ur.user_id = :id AND r.name = 'ADMIN')
                           AND NOT EXISTS (SELECT 1 FROM user_role ur JOIN role r ON r.id = ur.role_id
                                           JOIN app_user u ON u.id = ur.user_id
                                           WHERE ur.user_id <> :id AND r.name = 'ADMIN' AND u.enabled)
                        """).param("id", id).query(Boolean.class).single();
        if (onlyAdmin) {
            throw new AccountException("Du bist der einzige Admin. Ein Admin-Konto kann so nicht gelöscht werden.");
        }
        purge(id, a.email());
        log.info("Account {} deleted by its owner", id);
    }

    /**
     * Deletes an account whose contract was withdrawn, after the 30-day period (scheduled job, runs inside
     * a transaction). Shared projects stay usable for the other members: where the user is the only owner,
     * the longest-standing editor (otherwise reader) becomes owner.
     */
    void deleteWithdrawnAccount(long id) {
        Account a = account(id);
        jdbc.sql("SELECT id FROM app_user WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(Long.class)
                .single();
        for (Blocker b : blockers(id)) {
            jdbc.sql("""
                            UPDATE project_member SET role = 'OWNER'
                            WHERE project_id = :p AND user_id = (
                                SELECT user_id FROM project_member
                                WHERE project_id = :p AND user_id <> :u
                                ORDER BY CASE role WHEN 'EDITOR' THEN 0 ELSE 1 END, joined_at, user_id
                                LIMIT 1)
                            """).param("p", b.projectId()).param("u", id).update();
        }
        purge(id, a.email());
        log.info("Account {} deleted 30 days after withdrawal", id);
    }

    /** Deletes the account and its private content; shared content stays with the projects. */
    private void purge(long id, String email) {
        // projects where the user is the only member
        jdbc.sql("""
                        DELETE FROM project p
                        WHERE EXISTS (SELECT 1 FROM project_member m WHERE m.project_id = p.id AND m.user_id = :id)
                          AND NOT EXISTS (SELECT 1 FROM project_member m WHERE m.project_id = p.id AND m.user_id <> :id)
                        """).param("id", id).update();
        // private content in projects of others
        jdbc.sql("DELETE FROM knowledge_item WHERE created_by = :id AND private_item")
                .param("id", id)
                .update();
        jdbc.sql("DELETE FROM reference_attachment WHERE uploaded_by = :id AND NOT shared")
                .param("id", id)
                .update();
        sessions.endAll(email, null);
        forgetLoginFailures(email);
        // membership, roles and reset tokens cascade; author columns of shared content become NULL
        jdbc.sql("DELETE FROM app_user WHERE id = :id").param("id", id).update();
    }

    // ---------- one-time links (no login) ----------

    /** Whether a reset link is valid – shown before the form. */
    @Transactional(readOnly = true)
    public boolean isResetLinkValid(String token) {
        return tokens.userOf(token).isPresent();
    }

    /** Sets a new password with a one-time link; all sessions of the user end. */
    @Transactional
    public void resetPassword(String token, String newPassword) {
        validateNewPassword(newPassword);
        Optional<Long> userId = tokens.userOf(token);
        if (userId.isEmpty() || !tokens.consume(token)) {
            throw new AccountException("Dieser Link ist ungültig, abgelaufen oder wurde schon benutzt.");
        }
        Account a = account(userId.get());
        setPassword(a.id(), newPassword);
        sessions.endAll(a.email(), null);
        forgetLoginFailures(a.email());
        mailer.send(a.email(), "Dein CiteOlivia-Passwort wurde geändert", PASSWORD_CHANGED);
    }

    private static final String PASSWORD_CHANGED = """
            Hallo,

            das Passwort deines CiteOlivia-Kontos wurde soeben geändert. Andere Anmeldungen (auch im Word-Add-in) wurden beendet.

            Warst du das nicht? Antworte bitte sofort auf diese E-Mail.""";

    // ---------- helpers ----------

    private record Account(long id, String email, String passwordHash) {}

    private Account account(long id) {
        return jdbc.sql("SELECT id, email, password_hash FROM app_user WHERE id = :id")
                .param("id", id)
                .query((rs, n) -> new Account(rs.getLong(1), rs.getString(2), rs.getString(3)))
                .single();
    }

    private List<Blocker> blockers(long userId) {
        return jdbc.sql("""
                        SELECT p.id, p.name,
                               (SELECT count(*) FROM project_member o WHERE o.project_id = p.id AND o.user_id <> :u)
                        FROM project p JOIN project_member m ON m.project_id = p.id AND m.user_id = :u AND m.role = 'OWNER'
                        WHERE EXISTS (SELECT 1 FROM project_member o WHERE o.project_id = p.id AND o.user_id <> :u)
                          AND NOT EXISTS (SELECT 1 FROM project_member o
                                          WHERE o.project_id = p.id AND o.user_id <> :u AND o.role = 'OWNER')
                        ORDER BY p.name
                        """)
                .param("u", userId)
                .query((rs, n) -> new Blocker(rs.getLong(1), rs.getString(2), rs.getLong(3)))
                .list();
    }

    private void requirePassword(Account a, String password) {
        if (!passwordHasher.matches(password, a.passwordHash())) {
            throw new AccountException("Das Passwort ist falsch.");
        }
    }

    static void validateNewPassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
            throw new AccountException("Das neue Passwort muss 12 bis 128 Zeichen lang sein.");
        }
    }

    private void setPassword(long userId, String newPassword) {
        jdbc.sql("UPDATE app_user SET password_hash = :h WHERE id = :id")
                .param("h", passwordHasher.hash(newPassword))
                .param("id", userId)
                .update();
    }

    private void forgetLoginFailures(String email) {
        throttle.forget(email);
    }

    private static long me() {
        return ProjectAccess.requireCurrentUserId();
    }
}
