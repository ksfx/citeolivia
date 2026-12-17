package com.citeolivia.user;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Daily job (03:50) for the consequences of a withdrawal:
 *
 * <ul>
 *   <li>accounts withdrawn more than {@code citeolivia.withdrawal.deletion-days} (30) ago and still
 *       locked are deleted – unlocking by an administrator cancels the deletion
 *   <li>withdrawal records are deleted after the end of the {@code citeolivia.withdrawal.retention-years}
 *       (3) calendar year following their receipt (regular limitation period)
 * </ul>
 */
@Component
class WithdrawalRetention {

    private static final Logger log = LoggerFactory.getLogger(WithdrawalRetention.class);
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private final JdbcClient jdbc;
    private final AccountService accounts;
    private final TransactionTemplate tx;
    private final int deletionDays;
    private final int retentionYears;

    WithdrawalRetention(
            JdbcClient jdbc,
            AccountService accounts,
            TransactionTemplate tx,
            @Value("${citeolivia.withdrawal.deletion-days:30}") int deletionDays,
            @Value("${citeolivia.withdrawal.retention-years:3}") int retentionYears) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.tx = tx;
        this.deletionDays = deletionDays;
        this.retentionYears = retentionYears;
    }

    @Scheduled(cron = "0 50 3 * * *", zone = "Europe/Berlin")
    void run() {
        Instant now = Instant.now();
        int deleted = deleteWithdrawnAccounts(now);
        int records = deleteOldRecords(LocalDate.now(BERLIN));
        if (deleted + records > 0) {
            log.info("Withdrawal retention: {} accounts deleted, {} old withdrawal records removed", deleted, records);
        }
    }

    /** Deletes locked accounts whose withdrawal is older than the deletion period (one transaction each). */
    int deleteWithdrawnAccounts(Instant now) {
        List<Long> due = jdbc.sql("""
                        SELECT DISTINCT w.user_id FROM contract_withdrawal w JOIN app_user u ON u.id = w.user_id
                        WHERE w.received_at < :cutoff AND NOT u.enabled
                        """)
                .param("cutoff", java.sql.Timestamp.from(now.minus(deletionDays, ChronoUnit.DAYS)))
                .query(Long.class)
                .list();
        int n = 0;
        for (Long id : due) {
            try {
                tx.executeWithoutResult(status -> {
                    // keep the evidence; user_id becomes NULL through the foreign key
                    jdbc.sql("UPDATE contract_withdrawal SET account_deleted_at = now() WHERE user_id = :id")
                            .param("id", id)
                            .update();
                    accounts.deleteWithdrawnAccount(id);
                });
                n++;
            } catch (RuntimeException e) {
                log.warn("Withdrawn account {} could not be deleted: {}", id, e.getMessage());
            }
        }
        return n;
    }

    /** Deletes withdrawal records received before 1 January of ({@code today}'s year − retention years). */
    int deleteOldRecords(LocalDate today) {
        LocalDate keepFrom = LocalDate.of(today.getYear() - retentionYears, 1, 1);
        return jdbc.sql("DELETE FROM contract_withdrawal WHERE received_at < :keep")
                .param(
                        "keep",
                        java.sql.Timestamp.from(keepFrom.atStartOfDay(BERLIN).toInstant()))
                .update();
    }
}
