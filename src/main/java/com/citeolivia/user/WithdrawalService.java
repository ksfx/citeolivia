package com.citeolivia.user;

import com.citeolivia.security.ProjectAccess;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Electronic withdrawal function (AGB annex "Widerrufsbelehrung"): the user declares the withdrawal on
 * the account page; we store the declaration with date and time and confirm its receipt by e-mail
 * (durable medium). Only available while e-mail is configured.
 *
 * <p>Consequences (decided 17.12.2026): the contract ends, the account is locked immediately and all
 * sessions end. Shared projects stay usable for the other members. For {@code
 * citeolivia.withdrawal.deletion-days} (30) an administrator can hand out a copy of the data; afterwards
 * {@link WithdrawalRetention} deletes the account. Unlocking the account by an administrator cancels the
 * deletion. The declaration itself is kept as evidence until the end of the third calendar year.
 */
@Service
public class WithdrawalService {

    static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("dd.MM.yyyy 'um' HH:mm 'Uhr' (z)").withZone(ZoneId.of("Europe/Berlin"));

    static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ZoneId.of("Europe/Berlin"));

    private final JdbcClient jdbc;
    private final Mailer mailer;
    private final Sessions sessions;
    private final int deletionDays;

    WithdrawalService(
            JdbcClient jdbc,
            Mailer mailer,
            Sessions sessions,
            @Value("${citeolivia.withdrawal.deletion-days:30}") int deletionDays) {
        this.jdbc = jdbc;
        this.mailer = mailer;
        this.sessions = sessions;
        this.deletionDays = deletionDays;
    }

    /** Day on which an account withdrawn at {@code receivedAt} is deleted. */
    public Instant deletionDue(Instant receivedAt) {
        return receivedAt.plus(Duration.ofDays(deletionDays));
    }

    public record Withdrawal(String statement, Instant receivedAt) {

        public String receivedAtLabel() {
            return WHEN.format(receivedAt);
        }
    }

    public boolean isAvailable() {
        return mailer.isEnabled();
    }

    /** Withdrawal already declared by the current user (shown instead of the form). */
    @PreAuthorize("isAuthenticated()")
    @Transactional(readOnly = true)
    public Optional<Withdrawal> current() {
        return jdbc.sql("""
                        SELECT statement, received_at FROM contract_withdrawal WHERE user_id = :u
                        ORDER BY received_at DESC LIMIT 1
                        """)
                .param("u", ProjectAccess.requireCurrentUserId())
                .query((rs, n) ->
                        new Withdrawal(rs.getString(1), rs.getTimestamp(2).toInstant()))
                .optional();
    }

    @PreAuthorize("isAuthenticated()")
    @Transactional
    public Withdrawal declare() {
        if (!isAvailable()) {
            throw new AccountException(
                    "Der Online-Widerruf ist gerade nicht verfügbar. Bitte widerrufe per E-Mail oder Brief.");
        }
        long me = ProjectAccess.requireCurrentUserId();
        boolean onlyAdmin = jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM user_role ur JOIN role r ON r.id = ur.role_id
                                       WHERE ur.user_id = :id AND r.name = 'ADMIN')
                           AND NOT EXISTS (SELECT 1 FROM user_role ur JOIN role r ON r.id = ur.role_id
                                           JOIN app_user u ON u.id = ur.user_id
                                           WHERE ur.user_id <> :id AND r.name = 'ADMIN' AND u.enabled)
                        """).param("id", me).query(Boolean.class).single();
        if (onlyAdmin) {
            throw new AccountException(
                    "Du bist der einzige Admin. Bitte widerrufe per E-Mail an den Betreiber, damit der Betrieb"
                            + " weiterläuft.");
        }
        record U(String email, String name, Instant created) {}
        U u = jdbc.sql("SELECT email, display_name, created_at FROM app_user WHERE id = :id")
                .param("id", me)
                .query((rs, n) -> new U(
                        rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant()))
                .single();
        String statement = "Hiermit widerrufe ich den Vertrag über die Nutzung des persönlichen CiteOlivia-Kontos.\n"
                + "Vertrag abgeschlossen am: "
                + DateTimeFormatter.ofPattern("dd.MM.yyyy")
                        .withZone(ZoneId.of("Europe/Berlin"))
                        .format(u.created()) + "\n"
                + "Name: " + u.name() + "\n"
                + "E-Mail-Adresse des Kontos: " + u.email();
        Instant received = jdbc.sql("""
                        INSERT INTO contract_withdrawal (user_id, email, display_name, statement, confirmed_at)
                        VALUES (:u, :e, :n, :s, now()) RETURNING received_at
                        """)
                .param("u", me)
                .param("e", u.email())
                .param("n", u.name())
                .param("s", statement)
                .query((rs, n) -> rs.getTimestamp(1).toInstant())
                .single();
        Withdrawal w = new Withdrawal(statement, received);
        // the contract ends: lock the account, end all sessions, invalidate open reset links
        jdbc.sql("UPDATE app_user SET enabled = false WHERE id = :id")
                .param("id", me)
                .update();
        jdbc.sql("UPDATE password_reset_token SET used_at = now() WHERE user_id = :id AND used_at IS NULL")
                .param("id", me)
                .update();
        sessions.endAll(u.email(), null);
        mailer.send(u.email(), "Eingangsbestätigung: Widerruf deines CiteOlivia-Vertrags", """
                Hallo,

                wir haben deinen Widerruf am %s erhalten. Inhalt deiner Erklärung:

                %s

                Mit dem Widerruf endet der Nutzungsvertrag. Dein Konto ist ab sofort gesperrt. Gemeinsame Projekte
                bleiben für die anderen Mitglieder nutzbar.

                Bis zum %s kannst du eine Kopie deiner Daten anfordern – antworte dazu einfach auf diese E-Mail.
                Danach wird dein Konto mit deinen privaten Inhalten automatisch gelöscht.

                Bewahre diese E-Mail als Bestätigung auf.""".formatted(
                        w.receivedAtLabel(), statement, DAY.format(deletionDue(received))));
        return w;
    }
}
