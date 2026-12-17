package com.citeolivia.user;

import com.citeolivia.security.ProjectAccess;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Electronic withdrawal function (AGB annex "Widerrufsbelehrung"): the user declares the withdrawal on
 * the account page; we store the declaration with date and time and confirm its receipt by e-mail
 * (durable medium). Only available while e-mail is configured.
 *
 * <p>Consequences of the withdrawal (ending the contract, export on request, deletion after 30 days)
 * are handled by the operator for now; the account itself is not changed automatically.
 */
@Service
public class WithdrawalService {

    static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("dd.MM.yyyy 'um' HH:mm 'Uhr' (z)").withZone(ZoneId.of("Europe/Berlin"));

    private final JdbcClient jdbc;
    private final Mailer mailer;

    WithdrawalService(JdbcClient jdbc, Mailer mailer) {
        this.jdbc = jdbc;
        this.mailer = mailer;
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
        mailer.send(u.email(), "Eingangsbestätigung: Widerruf deines CiteOlivia-Vertrags", """
                Hallo,

                wir haben deinen Widerruf am %s erhalten. Inhalt deiner Erklärung:

                %s

                Mit dem Widerruf endet der Nutzungsvertrag. Eine Kopie deiner Projektinhalte kannst du weiterhin anfordern
                (siehe AGB Ziffer 8). Bewahre diese E-Mail als Bestätigung auf.""".formatted(
                        w.receivedAtLabel(), statement));
        return w;
    }
}
