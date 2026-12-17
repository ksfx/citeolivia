package com.citeolivia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** P7: course code at registration, server-side events, pilot figures for admins. */
@SpringBootTest(properties = "citeolivia.metrics.min-course-size=3")
@ActiveProfiles("test")
@AutoConfigureMockMvc
@org.springframework.context.annotation.Import(com.citeolivia.user.MetricsRetentionAccess.class)
class PilotMetricsTests {

    private static final String PASSWORD = "correct-horse-battery";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private Cookie admin;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.sql("TRUNCATE app_user, spring_session CASCADE").update();
        register("admin@example.com", null);
        admin = login("/login", "admin@example.com", "SESSION");
    }

    private void register(String email, String course) throws Exception {
        var request = post("/register")
                .with(csrf())
                .param("email", email)
                .param("displayName", "X")
                .param("password", PASSWORD)
                .param("passwordConfirm", PASSWORD);
        if (course != null) {
            request.param("kurs", course);
        }
        mvc.perform(request);
    }

    private Cookie login(String page, String email, String cookie) throws Exception {
        return mvc.perform(formLogin(page).userParameter("email").user(email).password(PASSWORD))
                .andReturn()
                .getResponse()
                .getCookie(cookie);
    }

    private long userId(String email) {
        return jdbc.sql("SELECT id FROM app_user WHERE email = :e")
                .param("e", email)
                .query(Long.class)
                .single();
    }

    private List<String> events(String email) {
        return jdbc.sql("SELECT type FROM usage_event WHERE user_id = :u ORDER BY type")
                .param("u", userId(email))
                .query(String.class)
                .list();
    }

    @Test
    void courseLinkPrefillsTheFormAndIsStoredWithTheAccount() throws Exception {
        mvc.perform(get("/register").param("kurs", "ws26-medien"))
                .andExpect(content().string(containsString("Kurs: WS26-MEDIEN")))
                .andExpect(content().string(containsString("value=\"WS26-MEDIEN\"")));
        register("anna@example.com", "ws26-medien");
        register("ben@example.com", "<script>");
        assertThat(jdbc.sql("SELECT course_code FROM app_user WHERE email = 'anna@example.com'")
                        .query(String.class)
                        .single())
                .isEqualTo("WS26-MEDIEN");
        assertThat(jdbc.sql("SELECT course_code FROM app_user WHERE email = 'ben@example.com'")
                        .query(String.class)
                        .optional())
                .isEmpty();
        assertThat(events("anna@example.com")).containsExactly("REGISTERED");
    }

    @Test
    void firstReferenceWordCitationAndActiveDaysAreRecordedOncePerDay() throws Exception {
        register("anna@example.com", "WS26");
        Cookie app = login("/login", "anna@example.com", "SESSION");
        String location = mvc.perform(post("/projects")
                        .cookie(app)
                        .with(csrf())
                        .param("name", "P")
                        .param("thesisOutline", "false"))
                .andReturn()
                .getResponse()
                .getRedirectedUrl();
        String base = location.replace("/references", "");
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(base + "/references")
                    .cookie(app)
                    .with(csrf())
                    .param("draft.type", "BOOK")
                    .param("draft.title", "Titel " + i));
        }
        long refId = jdbc.sql("SELECT min(id) FROM reference_entry")
                .query(Long.class)
                .single();
        Cookie word = login("/word/login", "anna@example.com", "CO_WORD_SESSION");
        mvc.perform(post("/word" + base + "/citations")
                        .cookie(word)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"citations\":[{\"referenceId\":" + refId + ",\"pages\":\"12\"}]}"))
                .andExpect(status().isOk());

        assertThat(events("anna@example.com"))
                .containsExactly("ACTIVE", "REFERENCE_CREATED", "REGISTERED", "WORD_CITATION");
        // nothing but type and day is stored
        assertThat(jdbc.sql("SELECT count(*) FROM information_schema.columns WHERE table_name = 'usage_event'")
                        .query(Long.class)
                        .single())
                .isEqualTo(4);
    }

    @Test
    void adminSeesPilotGoalsPerCourseWithCompletedWindowsOnly() throws Exception {
        register("a@example.com", "WS26");
        register("b@example.com", "WS26");
        register("c@example.com", "WS26");
        // a: registered 40 days ago, Word citation on day 3, active again on day 12
        // b: registered 40 days ago, never cited, not back
        // c: registered yesterday, already cited (window still running)
        backdate("a@example.com", 40);
        backdate("b@example.com", 40);
        backdate("c@example.com", 1);
        event("a@example.com", "WORD_CITATION", 37);
        event("a@example.com", "ACTIVE", 28);
        event("c@example.com", "WORD_CITATION", 0);

        mvc.perform(get("/admin/pilot").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("WS26")))
                .andExpect(content().string(containsString("1 von 2 abgeschlossen")))
                .andExpect(content().string(containsString("+ 1 (läuft noch)")))
                .andExpect(content().string(containsString("50 %")));
        mvc.perform(get("/admin/pilot").cookie(admin).param("kurs", "ss27"))
                .andExpect(content().string(containsString("/register?kurs=SS27")));

        register("anna@example.com", null);
        Cookie anna = login("/login", "anna@example.com", "SESSION");
        mvc.perform(get("/admin/pilot").cookie(anna)).andExpect(status().isForbidden());
    }

    private void backdate(String email, int daysAgo) {
        jdbc.sql("UPDATE usage_event SET day = current_date - :d WHERE user_id = :u AND type = 'REGISTERED'")
                .param("d", daysAgo)
                .param("u", userId(email))
                .update();
    }

    private void event(String email, String type, int daysAgo) {
        jdbc.sql("INSERT INTO usage_event (user_id, type, day) VALUES (:u, :t, current_date - :d)")
                .param("u", userId(email))
                .param("t", type)
                .param("d", daysAgo)
                .update();
    }

    @Test
    void smallCoursesAreHiddenAndUsersCanObject() throws Exception {
        register("a@example.com", "KLEIN");
        register("b@example.com", "KLEIN");
        mvc.perform(get("/admin/pilot").cookie(admin))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("KLEIN"))))
                .andExpect(content().string(containsString("weniger als 3 Personen ausgeblendet")));

        Cookie a = login("/login", "a@example.com", "SESSION");
        mvc.perform(get("/account").cookie(a));
        assertThat(events("a@example.com")).isNotEmpty();
        mvc.perform(post("/account/statistics").cookie(a).with(csrf()).param("optOut", "true"));
        assertThat(events("a@example.com")).isEmpty();
        mvc.perform(get("/dashboard").cookie(login("/login", "a@example.com", "SESSION")));
        assertThat(events("a@example.com")).as("no new events after objection").isEmpty();
    }

    @Autowired
    com.citeolivia.user.MetricsRetentionAccess retention;

    @Test
    void eventsOlderThanTheRetentionPeriodAreDeleted() throws Exception {
        register("a@example.com", null);
        event("a@example.com", "ACTIVE", 500);
        event("a@example.com", "ACTIVE", 10);
        retention.purgeNow();
        assertThat(jdbc.sql("SELECT count(*) FROM usage_event WHERE day < current_date - 400")
                        .query(Long.class)
                        .single())
                .isZero();
        assertThat(events("a@example.com")).contains("ACTIVE", "REGISTERED");
    }
}
