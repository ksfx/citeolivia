package com.citeolivia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** P2: legal pages are only served when all operator details are set; no placeholders ever. */
class LegalPagesTests {

    private static final String PASSWORD = "correct-horse-battery";

    static void register(MockMvc mvc, String email) throws Exception {
        mvc.perform(post("/register")
                .with(csrf())
                .param("email", email)
                .param("displayName", "X")
                .param("password", PASSWORD)
                .param("passwordConfirm", PASSWORD));
    }

    /** Today's state: operator details are missing – pages, links and consent stay off. */
    @Nested
    @SpringBootTest
    @ActiveProfiles("test")
    @AutoConfigureMockMvc
    class WithoutOperatorDetails {

        @Autowired
        MockMvc mvc;

        @Autowired
        JdbcClient jdbc;

        @Test
        void supportPageIsPublicWithoutInventedContact() throws Exception {
            mvc.perform(get("/support"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("/word-add-in")))
                    .andExpect(content().string(containsString("sobald CiteOlivia offiziell startet")))
                    .andExpect(content().string(not(containsString("mailto:"))));
        }

        @BeforeEach
        void clean() {
            jdbc.sql("TRUNCATE app_user, spring_session CASCADE").update();
        }

        @Test
        void pagesAndLinksStayOff() throws Exception {
            for (String page : new String[] {"/impressum", "/datenschutz", "/agb", "/widerruf"}) {
                mvc.perform(get(page)).andExpect(status().isNotFound());
            }
            mvc.perform(get("/"))
                    .andExpect(content().string(not(containsString("/impressum"))))
                    .andExpect(content().string(not(containsString("/agb"))));
            mvc.perform(get("/register")).andExpect(content().string(not(containsString("akzeptierst du die"))));
            register(mvc, "anna@example.com");
            assertThat(jdbc.sql("SELECT terms_version FROM app_user WHERE email = 'anna@example.com'")
                            .query(String.class)
                            .optional())
                    .isEmpty();
        }
    }

    /** Clearly fake test values – only to render the pages. */
    @Nested
    @SpringBootTest(
            properties = {
                "citeolivia.operator.name=Testbetreiber GmbH",
                "citeolivia.operator.address=Teststraße 1 | 12345 Teststadt | Deutschland",
                "citeolivia.operator.email=kontakt@example.org",
                "citeolivia.operator.vat-id=DE000000000",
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
    class WithOperatorDetails {

        @Autowired
        MockMvc mvc;

        @Autowired
        JdbcClient jdbc;

        @Test
        void supportPageShowsTheOperatorContact() throws Exception {
            mvc.perform(get("/support"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("mailto:kontakt@example.org")))
                    .andExpect(content().string(containsString("/datenschutz")));
        }

        @BeforeEach
        void clean() {
            jdbc.sql("TRUNCATE app_user, spring_session CASCADE").update();
        }

        @Test
        void pagesArePublicAndContainNoPlaceholders() throws Exception {
            for (String page : new String[] {"/impressum", "/datenschutz", "/agb", "/widerruf"}) {
                String html = mvc.perform(get(page))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
                assertThat(html)
                        .as(page)
                        .doesNotContain("[")
                        .doesNotContain("]")
                        .contains("Testbetreiber GmbH");
            }
            mvc.perform(get("/datenschutz"))
                    .andExpect(content().string(containsString("Testhoster AG, Deutschland")))
                    .andExpect(content().string(containsString("weniger als <span>5</span> Personen")))
                    .andExpect(content().string(containsString("verlässlichen Quellenangaben")));
            mvc.perform(get("/impressum")).andExpect(content().string(containsString("Teststraße 1</span><br>")));
        }

        @Test
        void footerRegistrationAndConsentAreLinked() throws Exception {
            mvc.perform(get("/"))
                    .andExpect(content().string(containsString("href=\"/impressum\"")))
                    .andExpect(content().string(containsString("href=\"/datenschutz\"")));
            mvc.perform(get("/register"))
                    .andExpect(content().string(containsString("Mit der Registrierung akzeptierst du die")))
                    .andExpect(content().string(containsString("href=\"/widerruf\"")));
            register(mvc, "anna@example.com");
            assertThat(jdbc.sql("SELECT terms_version FROM app_user WHERE email = 'anna@example.com'")
                            .query(String.class)
                            .single())
                    .isEqualTo("2027-01-01");
            assertThat(jdbc.sql("SELECT terms_accepted_at IS NOT NULL FROM app_user WHERE email = 'anna@example.com'")
                            .query(Boolean.class)
                            .single())
                    .isTrue();
        }
    }
}
