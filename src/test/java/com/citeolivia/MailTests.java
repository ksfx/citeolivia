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
    @org.springframework.context.annotation.Import(com.citeolivia.user.WithdrawalRetentionAccess.class)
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

        @Autowired
        com.citeolivia.user.WithdrawalRetentionAccess retention;

        private Cookie admin;
        private Cookie anna;

        @BeforeEach
        void setUp() throws Exception {
            jdbc.sql("TRUNCATE app_user, spring_session, login_failure, contract_withdrawal CASCADE")
                    .update();
            admin = registerAndLogin("admin@example.com", "Admin"); // first user = admin
            anna = registerAndLogin("anna@example.com", "Anna");
            SENT.clear();
        }

        private Cookie registerAndLogin(String email, String name) throws Exception {
            mvc.perform(post("/register")
                    .with(csrf())
                    .param("email", email)
                    .param("displayName", name)
                    .param("password", PASSWORD)
                    .param("passwordConfirm", PASSWORD));
            return mvc.perform(formLogin("/login")
                            .userParameter("email")
                            .user(email)
                            .password(PASSWORD))
                    .andReturn()
                    .getResponse()
                    .getCookie("SESSION");
        }

        private long id(String email) {
            return jdbc.sql("SELECT id FROM app_user WHERE email = :e")
                    .param("e", email)
                    .query(Long.class)
                    .single();
        }

        private long createProject(Cookie who, String name) throws Exception {
            String location = mvc.perform(post("/projects")
                            .cookie(who)
                            .with(csrf())
                            .param("name", name)
                            .param("thesisOutline", "false"))
                    .andReturn()
                    .getResponse()
                    .getRedirectedUrl();
            return Long.parseLong(location.replaceAll("\\D+", " ").strip().split(" ")[0]);
        }

        private void invite(Cookie owner, long projectId, Cookie who, String role) throws Exception {
            String url = (String) mvc.perform(post("/projects/" + projectId + "/members/invitations")
                            .cookie(owner)
                            .with(csrf())
                            .param("role", role))
                    .andReturn()
                    .getFlashMap()
                    .get("inviteUrl");
            mvc.perform(post("/invite/" + url.substring(url.lastIndexOf('/') + 1))
                    .cookie(who)
                    .with(csrf()));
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

        /** Word add-in login (Winnie): link opens in the browser, the task pane stays with the add-in. */
        @Test
        void wordAddinLoginOffersForgotPasswordInTheBrowser() throws Exception {
            mvc.perform(get("/word/login"))
                    .andExpect(status().isOk())
                    .andExpect(
                            content()
                                    .string(
                                            containsString(
                                                    "href=\"/forgot-password\" target=\"_blank\" rel=\"noopener\">Passwort vergessen?</a>")));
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
        void electronicWithdrawalLocksTheAccountAndIsConfirmed() throws Exception {
            mvc.perform(get("/account").cookie(anna))
                    .andExpect(content().string(containsString("Widerruf bestätigen")));
            mvc.perform(post("/account/withdrawal").cookie(anna).with(csrf()))
                    .andExpect(redirectedUrl("/login?withdrawn"));
            assertThat(jdbc.sql("SELECT statement FROM contract_withdrawal")
                            .query(String.class)
                            .single())
                    .contains("Hiermit widerrufe ich den Vertrag")
                    .contains("anna@example.com");
            assertThat(awaitMails(1)).singleElement().satisfies(m -> {
                assertThat(m.getSubject()).contains("Eingangsbestätigung");
                assertThat(m.getText())
                        .contains("Hiermit widerrufe ich")
                        .containsPattern("\\d{2}\\.\\d{2}\\.\\d{4} um")
                        .contains("Konto ist ab sofort gesperrt")
                        .containsPattern("Bis zum \\d{2}\\.\\d{2}\\.\\d{4} kannst du eine Kopie");
            });
            // contract ended: locked, logged out, no new login
            mvc.perform(get("/account").cookie(anna)).andExpect(redirectedUrl("/login"));
            mvc.perform(formLogin("/login")
                            .userParameter("email")
                            .user("anna@example.com")
                            .password(PASSWORD))
                    .andExpect(redirectedUrl("/login?error"));
            mvc.perform(get("/admin/users").cookie(admin))
                    .andExpect(content().string(containsString("Löschung am")))
                    .andExpect(content().string(containsString("Datenkopie (ZIP)")));
        }

        @Test
        void theOnlyAdminCannotWithdrawOnline() throws Exception {
            mvc.perform(post("/account/withdrawal").cookie(admin).with(csrf()))
                    .andExpect(redirectedUrl("/account#withdrawal"));
            assertThat(jdbc.sql("SELECT count(*) FROM contract_withdrawal")
                            .query(Long.class)
                            .single())
                    .isZero();
            assertThat(jdbc.sql("SELECT enabled FROM app_user WHERE email = 'admin@example.com'")
                            .query(Boolean.class)
                            .single())
                    .isTrue();
        }

        @Test
        void adminHandsOutADataCopyOnlyAfterAWithdrawal() throws Exception {
            createProject(anna, "Annas Bachelorarbeit");
            long annaId = id("anna@example.com");
            mvc.perform(get("/admin/users/" + annaId + "/export.zip").cookie(admin))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/account/withdrawal").cookie(anna).with(csrf()));
            mvc.perform(get("/admin/users/" + annaId + "/export.zip").cookie(anna))
                    .andExpect(redirectedUrl("/login"));
            byte[] zip = mvc.perform(
                            get("/admin/users/" + annaId + "/export.zip").cookie(admin))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray();
            String names = new String(zip, java.nio.charset.StandardCharsets.ISO_8859_1);
            assertThat(names).contains("konto.md").contains("annas-bachelorarbeit");
            // the admin's own context is intact afterwards
            mvc.perform(get("/admin/users").cookie(admin)).andExpect(status().isOk());
        }

        @Test
        void withdrawnAccountsAreDeletedAfter30DaysAndSharedProjectsStay() throws Exception {
            Cookie ben = registerAndLogin("ben@example.com", "Ben");
            Cookie cara = registerAndLogin("cara@example.com", "Cara");
            long own = createProject(anna, "Nur Anna");
            long shared = createProject(anna, "Gruppenarbeit");
            invite(anna, shared, cara, "READER");
            invite(anna, shared, ben, "EDITOR");
            mvc.perform(post("/account/withdrawal").cookie(anna).with(csrf()));
            long annaId = id("anna@example.com");

            java.time.Instant now = java.time.Instant.now();
            assertThat(retention.deleteWithdrawnAccounts(now.plus(java.time.Duration.ofDays(29))))
                    .isZero();
            // unlocked by an admin = deletion cancelled
            jdbc.sql("UPDATE app_user SET enabled = true WHERE id = :id")
                    .param("id", annaId)
                    .update();
            assertThat(retention.deleteWithdrawnAccounts(now.plus(java.time.Duration.ofDays(31))))
                    .isZero();
            jdbc.sql("UPDATE app_user SET enabled = false WHERE id = :id")
                    .param("id", annaId)
                    .update();
            assertThat(retention.deleteWithdrawnAccounts(now.plus(java.time.Duration.ofDays(31))))
                    .isEqualTo(1);

            assertThat(jdbc.sql("SELECT count(*) FROM app_user WHERE id = :id")
                            .param("id", annaId)
                            .query(Long.class)
                            .single())
                    .isZero();
            assertThat(jdbc.sql("SELECT count(*) FROM project WHERE id = :p")
                            .param("p", own)
                            .query(Long.class)
                            .single())
                    .isZero();
            // the editor (not the earlier reader) becomes owner of the shared project
            assertThat(jdbc.sql("""
                                    SELECT u.email FROM project_member m JOIN app_user u ON u.id = m.user_id
                                    WHERE m.project_id = :p AND m.role = 'OWNER'
                                    """).param("p", shared).query(String.class).list())
                    .containsExactly("ben@example.com");
            mvc.perform(get("/projects/" + shared + "/settings").cookie(ben)).andExpect(status().isOk());
            // evidence stays
            assertThat(jdbc.sql("""
                                    SELECT user_id IS NULL AND account_deleted_at IS NOT NULL
                                    FROM contract_withdrawal WHERE email = 'anna@example.com'
                                    """).query(Boolean.class).single()).isTrue();
        }

        @Test
        void evidenceIsKeptUntilTheEndOfTheThirdCalendarYear() throws Exception {
            mvc.perform(post("/account/withdrawal").cookie(anna).with(csrf()));
            int year = java.time.LocalDate.now().getYear();
            assertThat(retention.deleteOldRecords(java.time.LocalDate.of(year + 3, 12, 31)))
                    .isZero();
            assertThat(retention.deleteOldRecords(java.time.LocalDate.of(year + 4, 1, 1)))
                    .isEqualTo(1);
        }
    }
}
