package com.citeolivia.user;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Daily (09:00): starts missing trials and reminds by e-mail 14 and 3 days before the trial ends. Only
 * while billing is switched on and enforced (a payment provider is available) and e-mail is configured.
 */
@Component
class TrialReminders {

    private static final Logger log = LoggerFactory.getLogger(TrialReminders.class);

    private final JdbcClient jdbc;
    private final BillingService billing;
    private final Mailer mailer;

    TrialReminders(JdbcClient jdbc, BillingService billing, Mailer mailer) {
        this.jdbc = jdbc;
        this.billing = billing;
        this.mailer = mailer;
    }

    @Scheduled(cron = "0 0 9 * * *", zone = "Europe/Berlin")
    void run() {
        billing.startTrials();
        int sent = remind(14, "trial_reminder_14_at") + remind(3, "trial_reminder_3_at");
        if (sent > 0) {
            log.info("{} trial reminders sent", sent);
        }
    }

    int remind(int days, String column) {
        if (!billing.isEnforced() || !mailer.isEnabled()) {
            return 0;
        }
        record Due(long id, String email, java.time.Instant endsAt) {}
        List<Due> due = jdbc.sql("""
                        SELECT u.id, u.email, u.trial_ends_at FROM app_user u
                        WHERE u.enabled AND NOT u.billing_exempt AND u.%1$s IS NULL
                          AND u.trial_ends_at > now() AND u.trial_ends_at <= now() + make_interval(days => :d)
                          AND NOT EXISTS (SELECT 1 FROM user_role ur JOIN role r ON r.id = ur.role_id
                                          WHERE ur.user_id = u.id AND r.name = 'ADMIN')
                          AND NOT EXISTS (SELECT 1 FROM subscription s WHERE s.user_id = u.id
                                          AND s.status = 'ACTIVE' AND s.paid_until > now())
                        """.formatted(column))
                .param("d", days)
                .query((rs, n) -> new Due(
                        rs.getLong(1), rs.getString(2), rs.getTimestamp(3).toInstant()))
                .list();
        for (Due d : due) {
            // mark first: a reminder is sent at most once, even if two instances run
            int marked = jdbc.sql("UPDATE app_user SET %1$s = now() WHERE id = :id AND %1$s IS NULL".formatted(column))
                    .param("id", d.id())
                    .update();
            if (marked == 1) {
                mailer.send(
                        d.email(),
                        "Deine CiteOlivia-Testphase endet am " + BillingService.DAY.format(d.endsAt()),
                        """
                        Hallo,

                        deine kostenlose Testphase endet am %s.

                        Danach kannst du alle deine Projekte weiter lesen und exportieren – es wird nichts gelöscht.
                        Neue Titel, Notizen und Änderungen sind dann mit dem Tarif möglich. Den Tarif kannst du auf
                        deiner Konto-Seite abschließen; er verlängert sich nicht automatisch.""".formatted(BillingService.DAY.format(d.endsAt())));
            }
        }
        return due.size();
    }
}
