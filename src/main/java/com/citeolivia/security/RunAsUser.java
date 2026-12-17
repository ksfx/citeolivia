package com.citeolivia.security;

import java.util.concurrent.Callable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

/**
 * Runs a single call with the permissions of another (possibly locked) user, so that the regular,
 * access-checked services produce exactly what that user would see. Only for administrative tasks that
 * are authorized and logged by the caller (data copy after a withdrawal). The previous security context
 * is always restored.
 */
@Component
public class RunAsUser {

    private final DatabaseUserDetailsService users;
    private final JdbcClient jdbc;

    RunAsUser(DatabaseUserDetailsService users, JdbcClient jdbc) {
        this.users = users;
        this.jdbc = jdbc;
    }

    public <T> T call(long userId, Callable<T> action) throws Exception {
        String email = jdbc.sql("SELECT email FROM app_user WHERE id = :id")
                .param("id", userId)
                .query(String.class)
                .single();
        UserDetails user = users.loadUserByUsername(email);
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
        SecurityContextHolder.setContext(context);
        try {
            return action.call();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
