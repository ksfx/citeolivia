package com.citeolivia.user;

import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Deletes usage events older than {@code citeolivia.metrics.retention-months} (daily, 03:40). */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class MetricsRetention {

    private static final Logger log = LoggerFactory.getLogger(MetricsRetention.class);

    private final JdbcClient jdbc;
    private final int months;

    MetricsRetention(JdbcClient jdbc, @Value("${citeolivia.metrics.retention-months:13}") int months) {
        this.jdbc = jdbc;
        this.months = months;
    }

    @Scheduled(cron = "0 40 3 * * *")
    void purge() {
        int n = deleteOlderThan(LocalDate.now().minusMonths(months));
        if (n > 0) {
            log.info("Deleted {} usage events older than {} months", n, months);
        }
    }

    int deleteOlderThan(LocalDate cutoff) {
        return jdbc.sql("DELETE FROM usage_event WHERE day < :c")
                .param("c", cutoff)
                .update();
    }
}
