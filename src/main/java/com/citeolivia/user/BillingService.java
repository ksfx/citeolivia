package com.citeolivia.user;

import com.citeolivia.security.ProjectAccess;
import com.citeolivia.security.ReadOnlyPolicy;
import java.net.URI;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Trial and paid plan (P9). Everything is behind {@code citeolivia.billing.enabled} (default: off):
 *
 * <ul>
 *   <li>Off: no trial dates, no banners, nobody is restricted.
 *   <li>On: every account gets a trial of {@code citeolivia.billing.trial-months} (3) – existing accounts
 *       from the day the function is switched on, new ones from their registration.
 *   <li>Read-only mode after the trial is only <em>enforced</em> while a {@link PaymentProvider} is
 *       available, so that nobody is restricted without a way to pay. Read-only means: read, export,
 *       manage members, delete own projects and the account – no new or changed content. Nothing is
 *       deleted.
 *   <li>Administrators and accounts marked {@code billing_exempt} are never restricted.
 * </ul>
 */
@Service
public class BillingService implements ReadOnlyPolicy {

    private static final Logger log = LoggerFactory.getLogger(BillingService.class);
    static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ZoneId.of("Europe/Berlin"));

    private final JdbcClient jdbc;
    private final Mailer mailer;
    private final ObjectProvider<PaymentProvider> providers;
    private final boolean enabled;
    private final int trialMonths;
    private final String planLabel;

    BillingService(
            JdbcClient jdbc,
            Mailer mailer,
            ObjectProvider<PaymentProvider> providers,
            @Value("${citeolivia.billing.enabled:false}") boolean enabled,
            @Value("${citeolivia.billing.trial-months:3}") int trialMonths,
            @Value("${citeolivia.billing.plan-label:}") String planLabel) {
        this.jdbc = jdbc;
        this.mailer = mailer;
        this.providers = providers;
        this.enabled = enabled;
        this.trialMonths = trialMonths;
        this.planLabel = planLabel == null || planLabel.isBlank() ? null : planLabel.strip();
    }

    public enum State {
        /** Within the trial. */
        TRIAL,
        /** Trial over, no paid plan: read and export only. */
        READ_ONLY,
        /** Trial over, but read-only is not enforced because no payment provider is available. */
        TRIAL_OVER,
        PAID,
        /** Administrators and accounts with free access. */
        FREE
    }

    /**
     * Billing state of an account for the templates.
     *
     * @param canOrder whether the "zahlungspflichtig bestellen" button can be offered (provider available
     *     and plan label configured); the legal pages must additionally be live
     */
    public record Status(State state, Instant trialEndsAt, Instant paidUntil, String planLabel, boolean canOrder) {

        public String trialEndsAtLabel() {
            return trialEndsAt == null ? null : DAY.format(trialEndsAt);
        }

        public String paidUntilLabel() {
            return paidUntil == null ? null : DAY.format(paidUntil);
        }

        public long daysLeft() {
            return trialEndsAt == null
                    ? 0
                    : Math.max(
                            0,
                            java.time.Duration.between(Instant.now(), trialEndsAt)
                                    .toDays());
        }

        public boolean readOnly() {
            return state == State.READ_ONLY;
        }

        /** Banner in the layout: last 14 days of the trial, or after it. */
        public boolean showBanner() {
            return state == State.READ_ONLY || state == State.TRIAL_OVER || (state == State.TRIAL && daysLeft() < 14);
        }
    }

    /** Whether the function is switched on at all. */
    public boolean isEnabled() {
        return enabled;
    }

    /** Whether read-only mode is enforced: switched on and a payment provider is available. */
    public boolean isEnforced() {
        return enabled && provider() != null;
    }

    public boolean canOrder() {
        return isEnforced() && planLabel != null;
    }

    private PaymentProvider provider() {
        PaymentProvider p = providers.getIfAvailable();
        return p != null && p.isAvailable() ? p : null;
    }

    @Override
    public boolean isReadOnly(long userId) {
        return isEnforced() && status(userId).state() == State.READ_ONLY;
    }

    /** Status of the current user; {@code null} while the function is switched off. */
    @PreAuthorize("isAuthenticated()")
    @Transactional(readOnly = true)
    public Status currentStatus() {
        return enabled ? status(ProjectAccess.requireCurrentUserId()) : null;
    }

    Status status(long userId) {
        record Row(Instant trialEndsAt, boolean free, Instant paidUntil) {}
        Row r = jdbc.sql("""
                        SELECT u.trial_ends_at,
                               u.billing_exempt OR EXISTS (SELECT 1 FROM user_role ur JOIN role ro ON ro.id = ur.role_id
                                                          WHERE ur.user_id = u.id AND ro.name = 'ADMIN'),
                               (SELECT max(s.paid_until) FROM subscription s
                                WHERE s.user_id = u.id AND s.status = 'ACTIVE')
                        FROM app_user u WHERE u.id = :id
                        """)
                .param("id", userId)
                .query((rs, n) -> new Row(
                        rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).toInstant(),
                        rs.getBoolean(2),
                        rs.getTimestamp(3) == null ? null : rs.getTimestamp(3).toInstant()))
                .optional()
                .orElse(new Row(null, false, null));
        Instant now = Instant.now();
        State state;
        if (r.free()) {
            state = State.FREE;
        } else if (r.paidUntil() != null && r.paidUntil().isAfter(now)) {
            state = State.PAID;
        } else if (r.trialEndsAt() == null || r.trialEndsAt().isAfter(now)) {
            state = State.TRIAL; // NULL: trial not started yet (job runs at startup and daily)
        } else {
            state = isEnforced() ? State.READ_ONLY : State.TRIAL_OVER;
        }
        return new Status(state, r.trialEndsAt(), r.paidUntil(), planLabel, canOrder());
    }

    /**
     * Starts the trial for all accounts without one – at startup and daily, only while switched on.
     * Existing accounts begin their trial on the day the function goes live.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public int startTrials() {
        if (!enabled) {
            return 0;
        }
        int n = jdbc.sql("""
                        UPDATE app_user SET trial_ends_at = GREATEST(created_at, now()) + make_interval(months => :m)
                        WHERE trial_ends_at IS NULL
                        """).param("m", trialMonths).update();
        if (n > 0) {
            log.info("Trial started for {} accounts ({} months)", n, trialMonths);
        }
        return n;
    }

    /** Sends the current user to the payment provider ("zahlungspflichtig bestellen"). */
    @PreAuthorize("isAuthenticated()")
    @Transactional(readOnly = true)
    public URI startCheckout(URI returnUrl) {
        PaymentProvider p = provider();
        if (!enabled || p == null || planLabel == null) {
            throw new AccountException("Die Bestellung ist gerade nicht möglich.");
        }
        long me = ProjectAccess.requireCurrentUserId();
        String email = jdbc.sql("SELECT email FROM app_user WHERE id = :id")
                .param("id", me)
                .query(String.class)
                .single();
        return p.startCheckout(new PaymentProvider.Checkout(me, email, planLabel, returnUrl));
    }

    /**
     * Called by the payment provider adapter after a verified payment: activates (or extends) the paid plan
     * and sends the contract confirmation. Idempotent per {@code (provider, externalId)}.
     */
    @Transactional
    public void activate(long userId, String provider, String externalId, Instant paidUntil) {
        boolean isNew = jdbc.sql("""
                        INSERT INTO subscription (user_id, provider, external_id, status, paid_until)
                        VALUES (:u, :p, :x, 'ACTIVE', :until)
                        ON CONFLICT (provider, external_id) DO UPDATE
                            SET status = 'ACTIVE', paid_until = EXCLUDED.paid_until, updated_at = now()
                        RETURNING (xmax = 0)
                        """)
                .param("u", userId)
                .param("p", provider)
                .param("x", externalId)
                .param("until", java.sql.Timestamp.from(paidUntil))
                .query(Boolean.class)
                .single();
        if (isNew) {
            jdbc.sql("SELECT email FROM app_user WHERE id = :id")
                    .param("id", userId)
                    .query(String.class)
                    .optional()
                    .ifPresent(email -> mailer.send(email, "Vertragsbestätigung: dein CiteOlivia-Tarif", """
                            Hallo,

                            vielen Dank für deine Bestellung. Dein Tarif „%s“ ist aktiv und läuft bis zum %s.
                            Er verlängert sich nicht automatisch.

                            Die AGB und die Widerrufsbelehrung findest du auf der CiteOlivia-Website. Du kannst den
                            Vertrag innerhalb von 14 Tagen ohne Begründung widerrufen, auch online auf deiner Konto-Seite.
                            Bewahre diese E-Mail als Bestätigung auf.""".formatted(
                                    planLabel == null ? "CiteOlivia" : planLabel, DAY.format(paidUntil))));
        }
        log.info("Subscription {}/{} active for account {} until {}", provider, externalId, userId, paidUntil);
    }

    /** Called by the payment provider adapter, e.g. after a refund. */
    @Transactional
    public void cancel(String provider, String externalId) {
        jdbc.sql("""
                        UPDATE subscription SET status = 'CANCELLED', updated_at = now()
                        WHERE provider = :p AND external_id = :x
                        """).param("p", provider).param("x", externalId).update();
    }
}
