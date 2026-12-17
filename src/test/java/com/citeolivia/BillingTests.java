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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.citeolivia.user.BillingService;
import com.citeolivia.user.PaymentProvider;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** P9: trial, read-only mode after the trial, payment provider interface – all behind a switch. */
class BillingTests {

    private static final String PASSWORD = "correct-horse-battery";

    abstract static class Base {

        @Autowired
        MockMvc mvc;

        @Autowired
        JdbcClient jdbc;

        Cookie admin;
        Cookie anna;

        @BeforeEach
        void setUp() throws Exception {
            jdbc.sql("TRUNCATE app_user, spring_session, login_failure, contract_withdrawal CASCADE")
                    .update();
            admin = registerAndLogin("admin@example.com", "Admin"); // first user = admin
            anna = registerAndLogin("anna@example.com", "Anna");
        }

        Cookie registerAndLogin(String email, String name) throws Exception {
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

        void endTrial(String email) {
            jdbc.sql("UPDATE app_user SET trial_ends_at = now() - interval '1 day' WHERE email = :e")
                    .param("e", email)
                    .update();
        }

        Long createProject(Cookie who, String name) throws Exception {
            String location = mvc.perform(post("/projects")
                            .cookie(who)
                            .with(csrf())
                            .param("name", name)
                            .param("thesisOutline", "false"))
                    .andReturn()
                    .getResponse()
                    .getRedirectedUrl();
            return location == null || !location.startsWith("/projects/")
                    ? null
                    : Long.parseLong(location.replaceAll("\\D+", " ").strip().split(" ")[0]);
        }

        int addReference(Cookie who, long projectId) throws Exception {
            return mvc.perform(post("/projects/" + projectId + "/references")
                            .cookie(who)
                            .with(csrf())
                            .param("draft.type", "BOOK")
                            .param("draft.title", "Ein Buch")
                            .param("authors", "Müller, Anna"))
                    .andReturn()
                    .getResponse()
                    .getStatus();
        }
    }

    /** Default: switched off – no trial, no banner, nobody restricted. */
    @Nested
    @SpringBootTest
    @ActiveProfiles("test")
    @AutoConfigureMockMvc
    class SwitchedOff extends Base {

        @Test
        void nothingChanges() throws Exception {
            assertThat(jdbc.sql("SELECT count(*) FROM app_user WHERE trial_ends_at IS NOT NULL")
                            .query(Long.class)
                            .single())
                    .isZero();
            endTrial("anna@example.com");
            Long project = createProject(anna, "Bachelorarbeit");
            assertThat(project).isNotNull();
            assertThat(addReference(anna, project)).isEqualTo(302);
            mvc.perform(get("/account").cookie(anna))
                    .andExpect(content().string(not(containsString("id=\"plan\""))))
                    .andExpect(content().string(not(containsString("Testphase"))));
            mvc.perform(get("/admin/users").cookie(admin))
                    .andExpect(content().string(not(containsString("Kostenlos"))));
        }
    }

    /** Switched on, but no payment provider: trials run, but nobody is restricted. */
    @Nested
    @SpringBootTest(properties = "citeolivia.billing.enabled=true")
    @ActiveProfiles("test")
    @AutoConfigureMockMvc
    class SwitchedOnWithoutProvider extends Base {

        @Autowired
        BillingService billing;

        @Test
        void existingAccountsStartTheirTrialTodayAndAreNeverRestricted() throws Exception {
            jdbc.sql("UPDATE app_user SET created_at = now() - interval '2 years', trial_ends_at = NULL")
                    .update();
            assertThat(billing.startTrials()).isEqualTo(2);
            assertThat(jdbc.sql("""
                                    SELECT bool_and(trial_ends_at BETWEEN now() + interval '89 days'
                                                                      AND now() + interval '93 days')
                                    FROM app_user
                                    """).query(Boolean.class).single()).isTrue();

            endTrial("anna@example.com");
            assertThat(billing.isEnforced()).isFalse();
            Long project = createProject(anna, "Bachelorarbeit");
            assertThat(project).isNotNull();
            assertThat(addReference(anna, project)).isEqualTo(302);
            mvc.perform(get("/dashboard").cookie(anna))
                    .andExpect(content().string(containsString("vorerst weiter uneingeschränkt")))
                    .andExpect(content().string(not(containsString("zahlungspflichtig"))));
        }

        @Test
        void newAccountsGetThreeMonths() {
            assertThat(jdbc.sql("""
                                    SELECT trial_ends_at - created_at BETWEEN interval '89 days' AND interval '93 days'
                                    FROM app_user WHERE email = 'anna@example.com'
                                    """).query(Boolean.class).single()).isTrue();
        }
    }

    /** Switched on with a (fake) payment provider and e-mail: read-only after the trial. */
    @Nested
    @SpringBootTest(
            properties = {
                "citeolivia.billing.enabled=true",
                "citeolivia.billing.plan-label=Jahrestarif (Test)",
                "citeolivia.mail.from=CiteOlivia <noreply@example.org>"
            })
    @ActiveProfiles("test")
    @AutoConfigureMockMvc
    @Import(com.citeolivia.user.TrialRemindersAccess.class)
    class Enforced extends Base {

        static final List<SimpleMailMessage> SENT = new CopyOnWriteArrayList<>();

        @TestConfiguration
        static class Fakes {

            @Bean
            PaymentProvider testProvider() {
                return new PaymentProvider() {
                    @Override
                    public String name() {
                        return "test";
                    }

                    @Override
                    public boolean isAvailable() {
                        return true;
                    }

                    @Override
                    public URI startCheckout(Checkout checkout) {
                        return URI.create("https://pay.example.org/checkout?user=" + checkout.userId());
                    }
                };
            }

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
        BillingService billing;

        @Autowired
        com.citeolivia.user.TrialRemindersAccess reminders;

        private List<SimpleMailMessage> awaitMails(int count) throws InterruptedException {
            for (int i = 0; i < 100 && SENT.size() < count; i++) {
                Thread.sleep(50);
            }
            Thread.sleep(100);
            return List.copyOf(SENT);
        }

        @Test
        void afterTheTrialOnlyReadingAndExportingIsPossible() throws Exception {
            long project = createProject(anna, "Bachelorarbeit");
            assertThat(addReference(anna, project)).isEqualTo(302);
            endTrial("anna@example.com");

            assertThat(addReference(anna, project)).isEqualTo(403);
            assertThat(createProject(anna, "Noch eins")).isNull();
            mvc.perform(get("/projects/" + project + "/references").cookie(anna))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Ein Buch")))
                    .andExpect(content().string(containsString("Testphase ist am")));
            mvc.perform(get("/account/export.zip").cookie(anna)).andExpect(status().isOk());
            mvc.perform(get("/account").cookie(anna)).andExpect(content().string(containsString("Tarif")));
            // nothing is deleted
            assertThat(jdbc.sql("SELECT count(*) FROM reference_entry WHERE project_id = :p")
                            .param("p", project)
                            .query(Long.class)
                            .single())
                    .isEqualTo(1);
            // the admin is never restricted
            endTrial("admin@example.com");
            assertThat(createProject(admin, "Admin-Projekt")).isNotNull();
        }

        @Test
        void freeAccessAndPaidPlanLiftTheRestriction() throws Exception {
            long project = createProject(anna, "Bachelorarbeit");
            endTrial("anna@example.com");
            long annaId = jdbc.sql("SELECT id FROM app_user WHERE email = 'anna@example.com'")
                    .query(Long.class)
                    .single();

            mvc.perform(post("/admin/users/" + annaId + "/billing-exempt")
                            .cookie(admin)
                            .with(csrf())
                            .param("exempt", "true"))
                    .andExpect(redirectedUrl("/admin/users"));
            assertThat(addReference(anna, project)).isEqualTo(302);
            mvc.perform(post("/admin/users/" + annaId + "/billing-exempt")
                    .cookie(admin)
                    .with(csrf())
                    .param("exempt", "false"));
            assertThat(addReference(anna, project)).isEqualTo(403);
            // only admins may grant free access
            mvc.perform(post("/admin/users/" + annaId + "/billing-exempt")
                            .cookie(anna)
                            .with(csrf())
                            .param("exempt", "true"))
                    .andExpect(status().isForbidden());

            SENT.clear();
            Instant until = Instant.now().plus(Duration.ofDays(365));
            billing.activate(annaId, "test", "sub_1", until);
            billing.activate(annaId, "test", "sub_1", until); // webhook repeated: idempotent
            assertThat(addReference(anna, project)).isEqualTo(302);
            assertThat(awaitMails(1))
                    .singleElement()
                    .satisfies(m -> assertThat(m.getSubject()).contains("Vertragsbestätigung"));
            mvc.perform(get("/account").cookie(anna)).andExpect(content().string(containsString("aktiv bis zum")));

            billing.cancel("test", "sub_1");
            assertThat(addReference(anna, project)).isEqualTo(403);
        }

        @Test
        void orderingNeedsTheLegalPages() throws Exception {
            // legal pages are not live in this test configuration: no button, no checkout
            mvc.perform(get("/account").cookie(anna))
                    .andExpect(content().string(not(containsString("zahlungspflichtig bestellen"))));
            mvc.perform(post("/account/order").cookie(anna).with(csrf())).andExpect(redirectedUrl("/account#plan"));
        }

        @Test
        void remindersAreSentOnce14And3DaysBefore() throws Exception {
            jdbc.sql("UPDATE app_user SET trial_ends_at = now() + interval '10 days' WHERE email = 'anna@example.com'")
                    .update();
            SENT.clear();
            reminders.runNow();
            reminders.runNow();
            assertThat(awaitMails(1)).singleElement().satisfies(m -> {
                assertThat(m.getTo()).containsExactly("anna@example.com");
                assertThat(m.getSubject()).startsWith("Deine CiteOlivia-Testphase endet am");
                assertThat(m.getText()).contains("es wird nichts gelöscht");
            });
            jdbc.sql("UPDATE app_user SET trial_ends_at = now() + interval '2 days' WHERE email = 'anna@example.com'")
                    .update();
            SENT.clear();
            reminders.runNow();
            assertThat(awaitMails(1)).hasSize(1);
        }
    }

    /** Ordering with live legal pages redirects to the provider. */
    @Nested
    @SpringBootTest(
            properties = {
                "citeolivia.billing.enabled=true",
                "citeolivia.billing.plan-label=Jahrestarif (Test)",
                "citeolivia.operator.name=Testbetreiber GmbH",
                "citeolivia.operator.address=Teststraße 1 | 12345 Teststadt | Deutschland",
                "citeolivia.operator.email=kontakt@example.org",
                "citeolivia.hosting.provider=Testhoster AG, Deutschland",
                "citeolivia.hosting.access-log=IP-Adresse, Zeitpunkt und angeforderte Adresse",
                "citeolivia.hosting.log-retention=7 Tagen",
                "citeolivia.privacy.authority=Testbehörde für Datenschutz, test@example.org",
                "citeolivia.privacy.inquiry-retention=bis zur Erledigung",
                "citeolivia.privacy.author-interest-confirmed=true",
                "citeolivia.privacy.effective-date=1. Januar 2027",
                "citeolivia.terms.version=2027-01-01",
                "citeolivia.terms.effective-date=1. Januar 2027",
                "citeolivia.terms.consumer-dispute=Wir nehmen an keinem Streitbeilegungsverfahren teil.",
                "citeolivia.legal.test-ignore-withdrawal-function=true"
            })
    @ActiveProfiles("test")
    @AutoConfigureMockMvc
    @Import(Enforced.Fakes.class)
    class Ordering extends Base {

        @Test
        void orderButtonLeadsToTheProvider() throws Exception {
            mvc.perform(get("/account").cookie(anna))
                    .andExpect(content().string(containsString("zahlungspflichtig bestellen")))
                    .andExpect(content().string(containsString("Jahrestarif (Test)")));
            mvc.perform(post("/account/order").cookie(anna).with(csrf()))
                    .andExpect(redirectedUrlPattern("https://pay.example.org/checkout?user=*"));
        }
    }
}
