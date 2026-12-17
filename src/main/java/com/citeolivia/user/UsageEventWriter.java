package com.citeolivia.user;

import java.time.LocalDate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes a usage event in its own transaction (called by {@link UsageEvents}). */
@Component
class UsageEventWriter {

    private final JdbcClient jdbc;

    UsageEventWriter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void write(long userId, UsageEvents.Type type) {
        jdbc.sql("""
                        INSERT INTO usage_event (user_id, type, day)
                        SELECT id, :t, :d FROM app_user WHERE id = :u AND NOT metrics_opt_out
                        ON CONFLICT (user_id, type, day) DO NOTHING
                        """)
                .param("u", userId)
                .param("t", type.name())
                .param("d", LocalDate.now())
                .update();
    }
}
