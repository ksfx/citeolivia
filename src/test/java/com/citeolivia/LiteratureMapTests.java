package com.citeolivia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.citeolivia.library.ReferenceDraft;
import com.citeolivia.library.ReferenceType;
import com.citeolivia.library.map.OpenAlexClient;
import com.citeolivia.library.map.OpenAlexWork;
import jakarta.servlet.http.Cookie;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Literature map with a fake OpenAlex (no network in tests). */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class LiteratureMapTests {

    private static final String PASSWORD = "correct-horse-battery";
    static final AtomicInteger DOI_CALLS = new AtomicInteger();

    /** A cites B; both cite W9 ("Klassiker") which is not in the project. */
    @TestConfiguration
    static class FakeOpenAlex {

        @Bean
        @Primary
        OpenAlexClient fakeOpenAlexClient() {
            return new OpenAlexClient() {
                @Override
                public List<OpenAlexWork> worksByDoi(Collection<String> dois) {
                    DOI_CALLS.incrementAndGet();
                    return List.of(
                                    new OpenAlexWork("W1", "10.1000/a", "Titel A", 2020, 500, List.of("W2", "W9")),
                                    new OpenAlexWork("W2", "10.1000/b", "Titel B", 2010, 5000, List.of("W9")),
                                    // merged work: requested as arXiv DOI, answered with the published DOI
                                    new OpenAlexWork("W3", "10.2139/ssrn.1", "Titel C", 2024, 50, List.of("W1")))
                            .stream()
                            .filter(w -> dois.contains(w.doi())
                                    || (w.id().equals("W3") && dois.contains("10.48550/arxiv.1")))
                            .toList();
                }

                @Override
                public Optional<OpenAlexWork> workByDoi(String doi) {
                    return doi.equals("10.48550/arxiv.1")
                            ? Optional.of(new OpenAlexWork("W3", "10.2139/ssrn.1", "Titel C", 2024, 50, List.of("W1")))
                            : Optional.empty();
                }

                @Override
                public List<OpenAlexWork> worksById(Collection<String> ids) {
                    return ids.contains("W9")
                            ? List.of(new OpenAlexWork("W9", "10.1000/klassiker", "Der Klassiker", 1995, 90000, null))
                            : List.of();
                }

                @Override
                public Optional<ReferenceDraft> draftByDoi(String doi) {
                    ReferenceDraft d = new ReferenceDraft();
                    d.setType(ReferenceType.JOURNAL_ARTICLE);
                    d.setTitle("Der Klassiker");
                    d.setYear("1995");
                    d.setDoi(doi);
                    return Optional.of(d);
                }
            };
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private Cookie alice;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.sql("TRUNCATE app_user, spring_session, openalex_work, openalex_doi CASCADE")
                .update();
        DOI_CALLS.set(0);
        alice = login("alice@example.com");
        String location = mvc.perform(post("/projects")
                        .cookie(alice)
                        .with(csrf())
                        .param("name", "Karte")
                        .param("thesisOutline", "false"))
                .andReturn()
                .getResponse()
                .getRedirectedUrl();
        base = location.replace("/references", "");
        for (String[] r : new String[][] {
            {"Titel A", "10.1000/a"}, {"Titel B", "10.1000/b"}, {"Titel C", "10.48550/arXiv.1"}, {"Ohne DOI", ""}
        }) {
            mvc.perform(post(base + "/references")
                    .cookie(alice)
                    .with(csrf())
                    .param("draft.type", "JOURNAL_ARTICLE")
                    .param("draft.title", r[0])
                    .param("draft.year", "2020")
                    .param("draft.doi", r[1]));
        }
    }

    private Cookie login(String email) throws Exception {
        mvc.perform(post("/register")
                .with(csrf())
                .param("email", email)
                .param("displayName", email.substring(0, 3))
                .param("password", PASSWORD)
                .param("passwordConfirm", PASSWORD));
        return mvc.perform(
                        formLogin("/login").userParameter("email").user(email).password(PASSWORD))
                .andReturn()
                .getResponse()
                .getCookie("SESSION");
    }

    @Test
    void mapShowsReferencesCitationLinesAndSuggestions() throws Exception {
        mvc.perform(get(base + "/map").cookie(alice))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/map/content")));
        mvc.perform(get(base + "/map/content").cookie(alice).header("HX-Request", "true"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<svg")))
                .andExpect(content().string(containsString("Der Klassiker")))
                .andExpect(content().string(containsString("zitiert von 2 deiner Titel")))
                .andExpect(content().string(containsString("1 ohne DOI")))
                // merged work (other canonical DOI) is placed, not reported as unknown – regression for a crash
                .andExpect(content().string(containsString("Titel C")))
                .andExpect(content().string(containsString("0 nicht bei OpenAlex")))
                .andExpect(content().string(not(containsString("<html"))));
        // second view comes from the cache
        mvc.perform(get(base + "/map/content").cookie(alice));
        assertThat(DOI_CALLS.get()).isEqualTo(1);
    }

    @Test
    void adoptingASuggestionAddsItOnceAndRequiresEditRights() throws Exception {
        mvc.perform(post(base + "/map/adopt").cookie(alice).with(csrf()).param("doi", "10.1000/klassiker"))
                .andExpect(flash().attribute("message", containsString("übernommen")));
        mvc.perform(post(base + "/map/adopt").cookie(alice).with(csrf()).param("doi", "10.1000/KLASSIKER"))
                .andExpect(flash().attribute("error", containsString("schon im Projekt")));
        assertThat(jdbc.sql("SELECT count(*) FROM reference_entry WHERE lower(doi) = '10.1000/klassiker'")
                        .query(Long.class)
                        .single())
                .isEqualTo(1);

        Cookie bob = login("bob@example.com");
        mvc.perform(get(base + "/map/content").cookie(bob)).andExpect(status().isForbidden());
        mvc.perform(post(base + "/map/adopt").cookie(bob).with(csrf()).param("doi", "10.1000/x"))
                .andExpect(status().isForbidden());
    }
}
