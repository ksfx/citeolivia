package com.citeolivia.user;

import org.springframework.boot.test.context.TestComponent;

/** Test access to the package-private retention job. */
@TestComponent
public class MetricsRetentionAccess {

    private final MetricsRetention retention;

    MetricsRetentionAccess(MetricsRetention retention) {
        this.retention = retention;
    }

    public void purgeNow() {
        retention.purge();
    }
}
