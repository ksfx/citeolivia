package com.citeolivia;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;

/**
 * Links of the Word add-in to the legal pages (only when they are live, P2) and to "forgot password"
 * (only when mail is configured, P8; tested in {@code MailTests.WithMail}, to reuse its Spring context).
 * In the task pane they must open in the browser (target=_blank).
 */
class WordAddinLinksTests {

    private static final String PASSWORD = "correct-horse-battery";

    static Cookie wordSession(MockMvc mvc, JdbcClient jdbc) throws Exception {
        jdbc.sql("TRUNCATE app_user, spring_session CASCADE").update();
        mvc.perform(post("/register")
                .with(csrf())
                .param("email", "links@example.com")
                .param("displayName", "Links")
                .param("password", PASSWORD)
                .param("passwordConfirm", PASSWORD));
        return mvc.perform(formLogin("/word/login")
                        .userParameter("email")
                        .user("links@example.com")
                        .password(PASSWORD))
                .andReturn()
                .getResponse()
                .getCookie("CO_WORD_SESSION");
    }

    @Nested
    @SpringBootTest
    @ActiveProfiles("test")
    @AutoConfigureMockMvc
    class Off {

        @Autowired
        MockMvc mvc;

        @Autowired
        JdbcClient jdbc;

        @Test
        void noLegalOrPasswordLinksWithoutOperatorDetailsAndMail() throws Exception {
            mvc.perform(get("/word/login"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("/datenschutz"))))
                    .andExpect(content().string(not(containsString("/impressum"))))
                    .andExpect(content().string(not(containsString("Passwort vergessen"))));
            mvc.perform(get("/word/taskpane").cookie(wordSession(mvc, jdbc)))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("/datenschutz"))));
        }
    }

    /** Same properties as {@code LegalPagesTests.WithOperatorDetails}, so the Spring context is shared. */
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
    class LegalLive {

        @Autowired
        MockMvc mvc;

        @Autowired
        JdbcClient jdbc;

        private Cookie session;

        @BeforeEach
        void login() throws Exception {
            session = wordSession(mvc, jdbc);
        }

        @Test
        void loginAndTaskpaneLinkTheLegalPagesInTheBrowser() throws Exception {
            for (var request : new RequestBuilder[] {
                get("/word/login"), get("/word/taskpane").cookie(session)
            }) {
                mvc.perform(request)
                        .andExpect(status().isOk())
                        .andExpect(content()
                                .string(containsString(
                                        "href=\"/datenschutz\" target=\"_blank\" rel=\"noopener\">Datenschutz</a>")))
                        .andExpect(content()
                                .string(containsString(
                                        "href=\"/impressum\" target=\"_blank\" rel=\"noopener\">Impressum</a>")))
                        .andExpect(content()
                                .string(containsString(
                                        "href=\"/widerruf\" target=\"_blank\" rel=\"noopener\">Widerruf</a>")));
            }
            mvc.perform(get("/datenschutz")).andExpect(status().isOk());
        }

        @Test
        void manifestNamesTheOperatorAsProvider() throws Exception {
            mvc.perform(get("/word/manifest.xml"))
                    .andExpect(content().string(containsString("<ProviderName>Testbetreiber GmbH</ProviderName>")));
        }
    }
}
