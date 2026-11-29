package com.citeolivia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Shared projects: invitation links, roles, private knowledge items and PDFs, concurrent edits. */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class MembershipTests {

    private static final String PASSWORD = "correct-horse-battery";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private Cookie alice;
    private Cookie bob;
    private long projectId;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.sql("TRUNCATE app_user, spring_session CASCADE").update();
        alice = registerAndLogin("alice@example.com", "Alice");
        bob = registerAndLogin("bob@example.com", "Bob");
        String location = mvc.perform(post("/projects")
                        .cookie(alice)
                        .with(csrf())
                        .param("name", "Hausarbeit")
                        .param("thesisOutline", "false"))
                .andReturn()
                .getResponse()
                .getRedirectedUrl();
        projectId = Long.parseLong(location.replaceAll("\\D+", " ").strip().split(" ")[0]);
        base = "/projects/" + projectId;
    }

    private Cookie registerAndLogin(String email, String name) throws Exception {
        mvc.perform(post("/register")
                .with(csrf())
                .param("email", email)
                .param("displayName", name)
                .param("password", PASSWORD)
                .param("passwordConfirm", PASSWORD));
        return mvc.perform(
                        formLogin("/login").userParameter("email").user(email).password(PASSWORD))
                .andReturn()
                .getResponse()
                .getCookie("SESSION");
    }

    /** Alice creates an invitation link and returns its token. */
    private String invite(String role) throws Exception {
        String url = (String) mvc.perform(post(base + "/members/invitations")
                        .cookie(alice)
                        .with(csrf())
                        .param("role", role)
                        .param("days", "7"))
                .andExpect(status().is3xxRedirection())
                .andReturn()
                .getFlashMap()
                .get("inviteUrl");
        assertThat(url).contains("/invite/");
        return url.substring(url.lastIndexOf('/') + 1);
    }

    private void join(Cookie who, String token) throws Exception {
        mvc.perform(post("/invite/" + token).cookie(who).with(csrf())).andExpect(redirectedUrl(base + "/references"));
    }

    private long createReference(Cookie who, String title) throws Exception {
        String location = mvc.perform(post(base + "/references")
                        .cookie(who)
                        .with(csrf())
                        .param("draft.type", "BOOK")
                        .param("draft.title", title)
                        .param("authors", "Müller, Anna"))
                .andExpect(status().is3xxRedirection())
                .andReturn()
                .getResponse()
                .getRedirectedUrl();
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    private String role(String email) {
        return jdbc.sql("""
                        SELECT m.role FROM project_member m JOIN app_user u ON u.id = m.user_id
                        WHERE m.project_id = :p AND u.email = :e
                        """)
                .param("p", projectId)
                .param("e", email)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    @Test
    void creatorIsOwnerAndOthersHaveNoAccess() throws Exception {
        assertThat(role("alice@example.com")).isEqualTo("OWNER");
        mvc.perform(get(base + "/references").cookie(bob)).andExpect(status().isForbidden());
        mvc.perform(get(base + "/members").cookie(bob)).andExpect(status().isForbidden());
    }

    @Test
    void invitationLinkMakesEditorWhoCanWorkInTheProject() throws Exception {
        String token = invite("EDITOR");
        // the token itself is never stored
        assertThat(jdbc.sql("SELECT count(*) FROM project_invitation WHERE token_hash = :t")
                        .param("t", token)
                        .query(Long.class)
                        .single())
                .isZero();

        mvc.perform(get("/invite/" + token).cookie(bob))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("„Hausarbeit“")))
                .andExpect(content().string(containsString("Bearbeiten")));
        join(bob, token);
        assertThat(role("bob@example.com")).isEqualTo("EDITOR");

        long ref = createReference(bob, "Von Bob angelegt");
        mvc.perform(get(base + "/references/" + ref).cookie(alice))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Angelegt von <span>Bob</span>")));
        mvc.perform(get("/dashboard").cookie(bob))
                .andExpect(content().string(containsString("Hausarbeit")))
                .andExpect(content().string(containsString("gemeinsam · 2 Mitglieder")));
        // editors cannot manage members
        mvc.perform(post(base + "/members/invitations").cookie(bob).with(csrf()).param("role", "EDITOR"))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/delete").cookie(bob).with(csrf())).andExpect(status().isForbidden());
    }

    @Test
    void anonymousVisitorsLogInAndComeBackToTheInvitation() throws Exception {
        String token = invite("READER");
        // Spring Session keeps the session in the SESSION cookie
        Cookie anonymous = mvc.perform(get("/invite/" + token))
                .andExpect(redirectedUrl("/login"))
                .andReturn()
                .getResponse()
                .getCookie("SESSION");
        String target = mvc.perform(post("/login")
                        .cookie(anonymous)
                        .with(csrf())
                        .param("email", "bob@example.com")
                        .param("password", PASSWORD))
                .andReturn()
                .getResponse()
                .getRedirectedUrl();
        assertThat(target).contains("/invite/" + token);
    }

    @Test
    void readersCanReadButNotChange() throws Exception {
        long ref = createReference(alice, "Grundlagenwerk");
        join(bob, invite("READER"));

        mvc.perform(get(base + "/references").cookie(bob))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Grundlagenwerk")))
                .andExpect(content().string(not(containsString("+ Titel hinzufügen"))));
        mvc.perform(get(base + "/references/" + ref).cookie(bob)).andExpect(status().isOk());
        mvc.perform(get(base + "/export.bib").cookie(bob)).andExpect(status().isOk());

        mvc.perform(get(base + "/references/new").cookie(bob)).andExpect(status().isForbidden());
        mvc.perform(get(base + "/references/" + ref + "/edit").cookie(bob)).andExpect(status().isForbidden());
        mvc.perform(post(base + "/references").cookie(bob).with(csrf()).param("draft.title", "X"))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/references/" + ref + "/delete").cookie(bob).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/citation-style").cookie(bob).with(csrf()).param("style", "DIN_ISO_690"))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/categories").cookie(bob).with(csrf()).param("name", "Kapitel"))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/references/" + ref + "/knowledge")
                        .cookie(bob)
                        .with(csrf())
                        .param("type", "COMMENT")
                        .param("text", "Hallo"))
                .andExpect(status().isForbidden());
        assertThat(jdbc.sql("SELECT count(*) FROM reference_entry WHERE project_id = :p")
                        .param("p", projectId)
                        .query(Long.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    void privateKnowledgeItemsAreOnlyVisibleToTheirAuthor() throws Exception {
        long ref = createReference(alice, "Quelle");
        join(bob, invite("EDITOR"));
        mvc.perform(post(base + "/references/" + ref + "/knowledge")
                .cookie(alice)
                .with(csrf())
                .header("HX-Request", "true")
                .param("type", "COMMENT")
                .param("text", "Geheime Idee von Alice")
                .param("privateItem", "true"));
        mvc.perform(post(base + "/references/" + ref + "/knowledge")
                .cookie(alice)
                .with(csrf())
                .header("HX-Request", "true")
                .param("type", "COMMENT")
                .param("text", "Gemeinsame Notiz"));
        long secret = jdbc.sql("SELECT id FROM knowledge_item WHERE private_item")
                .query(Long.class)
                .single();

        mvc.perform(get(base + "/references/" + ref).cookie(alice))
                .andExpect(content().string(containsString("Geheime Idee von Alice")));
        mvc.perform(get(base + "/references/" + ref).cookie(bob))
                .andExpect(content().string(containsString("Gemeinsame Notiz")))
                .andExpect(content().string(not(containsString("Geheime Idee"))));
        mvc.perform(get(base + "/knowledge").cookie(bob))
                .andExpect(content().string(not(containsString("Geheime Idee"))));
        mvc.perform(get(base + "/knowledge/export.md").cookie(bob))
                .andExpect(content().string(not(containsString("Geheime Idee"))));
        mvc.perform(get(base + "/knowledge/" + secret).cookie(bob)).andExpect(status().isNotFound());
        mvc.perform(post(base + "/knowledge/" + secret + "/delete").cookie(bob).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(jdbc.sql("SELECT count(*) FROM knowledge_item")
                        .query(Long.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    void uploaderDecidesWhoSeesAPdf() throws Exception {
        long ref = createReference(alice, "Mit PDF");
        join(bob, invite("EDITOR"));
        byte[] pdf = "%PDF-1.4\n%%EOF\n".getBytes(StandardCharsets.ISO_8859_1);
        mvc.perform(multipart(base + "/references/" + ref + "/attachments")
                .file(new MockMultipartFile("files", "verlag.pdf", "application/pdf", pdf))
                .cookie(alice)
                .with(csrf()));
        long file = jdbc.sql("SELECT id FROM reference_attachment")
                .query(Long.class)
                .single();

        // private by default
        mvc.perform(get(base + "/references/" + ref).cookie(bob))
                .andExpect(content().string(not(containsString("verlag.pdf"))));
        mvc.perform(get(base + "/attachments/" + file).cookie(bob)).andExpect(status().isNotFound());
        // only the uploader can share it
        mvc.perform(post(base + "/attachments/" + file + "/visibility")
                        .cookie(bob)
                        .with(csrf())
                        .param("referenceId", String.valueOf(ref))
                        .param("shared", "true"))
                .andExpect(status().isNotFound());
        mvc.perform(post(base + "/attachments/" + file + "/visibility")
                        .cookie(alice)
                        .with(csrf())
                        .param("referenceId", String.valueOf(ref))
                        .param("shared", "true"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get(base + "/references/" + ref).cookie(bob))
                .andExpect(content().string(containsString("verlag.pdf")));
        mvc.perform(get(base + "/attachments/" + file).cookie(bob))
                .andExpect(status().isOk())
                .andExpect(content().bytes(pdf));
    }

    @Test
    void theLastOwnerCannotLeaveOrBeDemoted() throws Exception {
        join(bob, invite("EDITOR"));
        long aliceId = jdbc.sql("SELECT id FROM app_user WHERE email = 'alice@example.com'")
                .query(Long.class)
                .single();
        long bobId = jdbc.sql("SELECT id FROM app_user WHERE email = 'bob@example.com'")
                .query(Long.class)
                .single();

        mvc.perform(post(base + "/members/leave").cookie(alice).with(csrf()))
                .andExpect(flash().attribute("error", containsString("einzige Eigentümer")));
        mvc.perform(post(base + "/members/" + aliceId + "/role")
                        .cookie(alice)
                        .with(csrf())
                        .param("role", "READER"))
                .andExpect(flash().attribute("error", containsString("mindestens einen Eigentümer")));
        assertThat(role("alice@example.com")).isEqualTo("OWNER");

        mvc.perform(post(base + "/members/" + bobId + "/role")
                .cookie(alice)
                .with(csrf())
                .param("role", "OWNER"));
        mvc.perform(post(base + "/members/leave").cookie(alice).with(csrf())).andExpect(redirectedUrl("/dashboard"));
        assertThat(role("alice@example.com")).isNull();
        assertThat(role("bob@example.com")).isEqualTo("OWNER");
        mvc.perform(get(base + "/references").cookie(alice)).andExpect(status().isForbidden());
    }

    @Test
    void revokedOrUnknownLinksDoNotWork() throws Exception {
        String token = invite("EDITOR");
        long invitationId =
                jdbc.sql("SELECT id FROM project_invitation").query(Long.class).single();
        mvc.perform(post(base + "/members/invitations/" + invitationId + "/revoke")
                .cookie(alice)
                .with(csrf()));

        mvc.perform(get("/invite/" + token).cookie(bob))
                .andExpect(content().string(containsString("ungültig, abgelaufen oder wurde widerrufen")))
                .andExpect(content().string(not(containsString("Hausarbeit"))));
        mvc.perform(post("/invite/" + token).cookie(bob).with(csrf()));
        mvc.perform(post("/invite/" + "x".repeat(43)).cookie(bob).with(csrf()));
        assertThat(role("bob@example.com")).isNull();
    }

    @Test
    void concurrentEditsAreDetectedInsteadOfOverwritten() throws Exception {
        long ref = createReference(alice, "Ursprünglicher Titel");
        join(bob, invite("EDITOR"));
        long version = jdbc.sql("SELECT version FROM reference_entry WHERE id = :id")
                .param("id", ref)
                .query(Long.class)
                .single();

        // Bob saves first ...
        mvc.perform(post(base + "/references/" + ref)
                        .cookie(bob)
                        .with(csrf())
                        .param("draft.type", "BOOK")
                        .param("draft.title", "Titel von Bob")
                        .param("version", String.valueOf(version)))
                .andExpect(status().is3xxRedirection());
        // ... then Alice with the version she loaded before
        mvc.perform(post(base + "/references/" + ref)
                        .cookie(alice)
                        .with(csrf())
                        .param("draft.type", "BOOK")
                        .param("draft.title", "Titel von Alice")
                        .param("version", String.valueOf(version)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("inzwischen von Bob geändert")));
        assertThat(jdbc.sql("SELECT title FROM reference_entry WHERE id = :id")
                        .param("id", ref)
                        .query(String.class)
                        .single())
                .isEqualTo("Titel von Bob");
    }
}
