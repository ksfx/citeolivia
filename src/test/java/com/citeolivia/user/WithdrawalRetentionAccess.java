package com.citeolivia.user;

import java.time.Instant;
import java.time.LocalDate;
import org.springframework.boot.test.context.TestComponent;

/** Test access to the package-private withdrawal retention job. */
@TestComponent
public class WithdrawalRetentionAccess {

    private final WithdrawalRetention retention;

    WithdrawalRetentionAccess(WithdrawalRetention retention) {
        this.retention = retention;
    }

    public int deleteWithdrawnAccounts(Instant now) {
        return retention.deleteWithdrawnAccounts(now);
    }

    public int deleteOldRecords(LocalDate today) {
        return retention.deleteOldRecords(today);
    }
}
