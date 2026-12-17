package com.citeolivia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** P3: failed logins are throttled per address (and per IP), for the web app and the Word add-in. */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class LoginThrottleTests {

    private static final String PASSWORD = "correct-horse-battery";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    /** Do not leave blocked addresses or IPs behind for the following test classes. */
    @AfterEach
    void forgetFailures() {
        jdbc.sql("TRUNCATE login_failure").update();
    }

    @BeforeEach
    void setUp() throws Exception {
        jdbc.sql("TRUNCATE app_user, spring_session, login_failure CASCADE").update();
        mvc.perform(post("/register")
                .with(csrf())
                .param("email", "anna@example.com")
                .param("displayName", "Anna")
                .param("password", PASSWORD)
                .param("passwordConfirm", PASSWORD));
    }

    private void wrong(String email, String expectedUrl) throws Exception {
        mvc.perform(formLogin("/login").userParameter("email").user(email).password("wrong-password-123"))
                .andExpect(redirectedUrl(expectedUrl));
    }

    @Test
    void sixthAttemptIsRefusedEvenWithTheRightPassword() throws Exception {
        for (int i = 0; i < 5; i++) {
            wrong("anna@example.com", "/login?error");
        }
        mvc.perform(formLogin("/login")
                        .userParameter("email")
                        .user("anna@example.com")
                        .password(PASSWORD))
                .andExpect(redirectedUrl("/login?blocked"));

        // when the waiting time is over, the right password works and the counter starts again
        jdbc.sql("UPDATE login_failure SET blocked_until = now() - interval '1 second'")
                .update();
        mvc.perform(formLogin("/login")
                        .userParameter("email")
                        .user("anna@example.com")
                        .password(PASSWORD))
                .andExpect(redirectedUrl("/dashboard"));
        wrong("anna@example.com", "/login?error");
    }

    @Test
    void unknownAddressesBehaveExactlyLikeExistingOnes() throws Exception {
        for (int i = 0; i < 5; i++) {
            wrong("niemand@example.com", "/login?error");
        }
        wrong("niemand@example.com", "/login?blocked");
        // keys are stored as hashes only
        assertThat(jdbc.sql("SELECT count(*) FROM login_failure WHERE throttle_key LIKE '%niemand%'")
                        .query(Long.class)
                        .single())
                .isZero();
    }

    @Test
    void blockingIsPerAddressAndAlsoForTheWordLogin() throws Exception {
        for (int i = 0; i < 5; i++) {
            wrong("anna@example.com", "/login?error");
        }
        // another address from the same IP is not affected (IP limit is higher)
        mvc.perform(post("/register")
                .with(csrf())
                .param("email", "ben@example.com")
                .param("displayName", "Ben")
                .param("password", PASSWORD)
                .param("passwordConfirm", PASSWORD));
        mvc.perform(formLogin("/login")
                        .userParameter("email")
                        .user("ben@example.com")
                        .password(PASSWORD))
                .andExpect(redirectedUrl("/dashboard"));
        // the Word add-in login shares the counter
        mvc.perform(formLogin("/word/login")
                        .userParameter("email")
                        .user("anna@example.com")
                        .password(PASSWORD))
                .andExpect(redirectedUrl("/word/login?error&blocked"));
    }

    @Test
    void manyAddressesFromOneIpAreThrottledToo() throws Exception {
        for (int i = 0; i < 20; i++) {
            wrong("user" + i + "@example.com", "/login?error");
        }
        mvc.perform(formLogin("/login")
                        .userParameter("email")
                        .user("anna@example.com")
                        .password(PASSWORD))
                .andExpect(redirectedUrl("/login?blocked"));
    }
}
