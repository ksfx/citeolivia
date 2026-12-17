package com.citeolivia.user;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Ends login sessions (web app and Word add-in) stored by Spring Session JDBC. */
@Component
class Sessions {

    private final JdbcClient jdbc;

    Sessions(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** All sessions of the user, optionally except the one with {@code keepSessionId}. */
    int endAll(String email, String keepSessionId) {
        return jdbc.sql("""
                        DELETE FROM spring_session
                        WHERE principal_name = :e AND (CAST(:keep AS VARCHAR) IS NULL OR session_id <> :keep)
                        """).param("e", email).param("keep", keepSessionId).update();
    }
}
