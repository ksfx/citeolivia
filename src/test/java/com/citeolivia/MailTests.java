package com.citeolivia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** P8: e-mail, forgot password, notifications, electronic withdrawal. */
class MailTests {

    private static final String PASSWORD = "correct-horse-battery";

    /** Without SMTP configuration nothing is offered and nothing fails. */
    @Nested
    @SpringBootTest
    @ActiveProfiles("test")
    @AutoConfigureMockMvc
    class WithoutMail {

        @Autowired
        MockMvc mvc;

        @Test
        void forgotPasswordIsNotOffered() throws Exception {
            mvc.perform(get("/forgot-password")).andExpect(status().isNotFound());
            mvc.perform(post("/forgot-password").with(csrf()).param("email", "x@example.com"))
                    .andExpect(status().isNotFound());
            mvc.perform(get("/login")).andExpect(content().string(not(containsString("Passwort vergessen"))));
        }
    }

    @Nested
    @SpringBootTest(properties = "citeolivia.mail.from=CiteOlivia <noreply@example.org>")
    @ActiveProfiles("test")
    @AutoConfigureMockMvc
    class WithMail {

        static final List<SimpleMailMessage> SENT = new CopyOnWriteArrayList<>();

        @TestConfiguration
        static class FakeSmtp {

            @Bean
            JavaMailSender javaMailSender() {
                return new JavaMailSenderImpl() {
                    @Override
                    public void send(SimpleMailMessage... messages) {
                        SENT.addAll(List.of(messages));
                    }
                };
            }
        }

        @Autowired
        MockMvc mvc;

        @Autowired
        JdbcClient jdbc;

        private Cookie anna;

        @BeforeEach
        void setUp() throws Exception {
            jdbc.sql("TRUNCATE app_user, spring_session, login_failure, contract_withdrawal CASCADE")
                    .update();
            SENT.clear();
            mvc.perform(post("/register")
                    .with(csrf())
                    .param("email", "anna@example.com")
                    .param("displayName", "Anna")
                    .param("password", PASSWORD)
                    .param("passwordConfirm", PASSWORD));
            anna = mvc.perform(formLogin("/login")
                            .userParameter("email")
                            .user("anna@example.com")
                            .password(PASSWORD))
                    .andReturn()
                    .getResponse()
                    .getCookie("SESSION");
        }

        @AfterEach
        void forgetFailures() {
            jdbc.sql("TRUNCATE login_failure").update();
        }

        private List<SimpleMailMessage> awaitMails(int count) throws InterruptedException {
            for (int i = 0; i < 100 && SENT.size() < count; i++) {
                Thread.sleep(50);
            }
            Thread.sleep(100); // nothing more should arrive
            return List.copyOf(SENT);
        }

        @Test
        void forgotPasswordSendsAOneTimeLinkOnlyForExistingAccounts() throws Exception {
            mvc.perform(get("/login")).andExpect(content().string(containsString("Passwort vergessen?")));
            mvc.perform(post("/forgot-password").with(csrf()).param("email", "niemand@example.com"))
                    .andExpect(redirectedUrl("/forgot-password?sent"));
            assertThat(awaitMails(0)).isEmpty();

            mvc.perform(post("/forgot-password").with(csrf()).param("email", " ANNA@example.com "))
                    .andExpect(redirectedUrl("/forgot-password?sent"));
            List<SimpleMailMessage> mails = awaitMails(1);
            assertThat(mails).singleElement().satisfies(m -> {
                assertThat(m.getTo()).containsExactly("anna@example.com");
                assertThat(m.getFrom()).isEqualTo("CiteOlivia <noreply@example.org>");
                assertThat(m.getText()).contains("eine Stunde gültig");
            });
            Matcher link = Pattern.compile("(/reset-password/[A-Za-z0-9_-]+)")
                    .matcher(mails.get(0).getText());
            assertThat(link.find()).isTrue();

            SENT.clear();
            mvc.perform(post(link.group(1))
                            .with(csrf())
                            .param("newPassword", "brand-new-password-42")
                            .param("newPasswordConfirm", "brand-new-password-42"))
                    .andExpect(redirectedUrl("/login?passwordReset"));
            assertThat(awaitMails(1))
                    .singleElement()
                    .satisfies(m -> assertThat(m.getSubject()).contains("Passwort wurde geändert"));
            mvc.perform(formLogin("/login")
                            .userParameter("email")
                            .user("anna@example.com")
                            .password("brand-new-password-42"))
                    .andExpect(redirectedUrl("/dashboard"));
            assertThat(jdbc.sql(
                                    "SELECT expires_at - created_at BETWEEN interval '59 minutes' AND interval '61 minutes' FROM password_reset_token"
                                            + " WHERE purpose = 'FORGOT'")
                            .query(Boolean.class)
                            .single())
                    .isTrue();
        }

        @Test
        void atMostThreeMailsPerAddressAndHour() throws Exception {
            for (int i = 0; i < 5; i++) {
                mvc.perform(post("/forgot-password").with(csrf()).param("email", "anna@example.com"));
            }
            assertThat(awaitMails(3)).hasSize(3);
        }

        @Test
        void passwordAndEmailChangesAreConfirmed() throws Exception {
            mvc.perform(post("/account/password")
                    .cookie(anna)
                    .with(csrf())
                    .param("currentPassword", PASSWORD)
                    .param("newPassword", "brand-new-password-42")
                    .param("newPasswordConfirm", "brand-new-password-42"));
            assertThat(awaitMails(1))
                    .singleElement()
                    .satisfies(m -> assertThat(m.getTo()).containsExactly("anna@example.com"));
            SENT.clear();
            mvc.perform(post("/account/email")
                    .cookie(anna)
                    .with(csrf())
                    .param("password", "brand-new-password-42")
                    .param("newEmail", "anna.neu@example.com"));
            assertThat(awaitMails(2))
                    .extracting(m -> m.getTo()[0])
                    .containsExactlyInAnyOrder("anna@example.com", "anna.neu@example.com");
        }

        @Test
        void electronicWithdrawalIsStoredAndConfirmed() throws Exception {
            mvc.perform(get("/account").cookie(anna))
                    .andExpect(content().string(containsString("Widerruf bestätigen")));
            mvc.perform(post("/account/withdrawal").cookie(anna).with(csrf()))
                    .andExpect(redirectedUrl("/account#withdrawal"));
            assertThat(jdbc.sql("SELECT statement FROM contract_withdrawal")
                            .query(String.class)
                            .single())
                    .contains("Hiermit widerrufe ich den Vertrag")
                    .contains("anna@example.com");
            assertThat(awaitMails(1)).singleElement().satisfies(m -> {
                assertThat(m.getSubject()).contains("Eingangsbestätigung");
                assertThat(m.getText())
                        .contains("Hiermit widerrufe ich")
                        .containsPattern("\\d{2}\\.\\d{2}\\.\\d{4} um");
            });
            mvc.perform(get("/account").cookie(anna))
                    .andExpect(content().string(containsString("Dein Widerruf ist am")))
                    .andExpect(content().string(not(containsString("Widerruf bestätigen"))));
        }
    }
}
