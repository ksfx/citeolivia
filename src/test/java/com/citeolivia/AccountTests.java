package com.citeolivia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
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
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** P1: account page, export, deletion, admin reset link and locking. */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class AccountTests {

    private static final String PASSWORD = "correct-horse-battery";
    private static final String NEW_PASSWORD = "brand-new-password-42";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private Cookie admin;
    private Cookie anna;

    /** Do not leave blocked addresses or IPs behind for the following test classes. */
    @AfterEach
    void forgetFailures() {
        jdbc.sql("TRUNCATE login_failure").update();
    }

    @BeforeEach
    void setUp() throws Exception {
        jdbc.sql("TRUNCATE app_user, spring_session, login_failure CASCADE").update();
        admin = registerAndLogin("admin@example.com", "Admin"); // first user = admin
        anna = registerAndLogin("anna@example.com", "Anna");
    }

    private Cookie registerAndLogin(String email, String name) throws Exception {
        mvc.perform(post("/register")
                .with(csrf())
                .param("email", email)
                .param("displayName", name)
                .param("password", PASSWORD)
                .param("passwordConfirm", PASSWORD));
        return login(email, PASSWORD);
    }

    private Cookie login(String email, String password) throws Exception {
        return mvc.perform(
                        formLogin("/login").userParameter("email").user(email).password(password))
                .andReturn()
                .getResponse()
                .getCookie("SESSION");
    }

    private boolean loggedIn(Cookie session) throws Exception {
        return mvc.perform(get("/account").cookie(session))
                        .andReturn()
                        .getResponse()
                        .getStatus()
                == 200;
    }

    private long userId(String email) {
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

    private long createReference(Cookie who, long projectId, String title, String doi) throws Exception {
        String location = mvc.perform(post("/projects/" + projectId + "/references")
                        .cookie(who)
                        .with(csrf())
                        .param("draft.type", "JOURNAL_ARTICLE")
                        .param("draft.title", title)
                        .param("draft.doi", doi)
                        .param("authors", "Müller, Anna"))
                .andReturn()
                .getResponse()
                .getRedirectedUrl();
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    private void invite(Cookie owner, long projectId, Cookie who) throws Exception {
        String url = (String) mvc.perform(post("/projects/" + projectId + "/members/invitations")
                        .cookie(owner)
                        .with(csrf())
                        .param("role", "EDITOR"))
                .andReturn()
                .getFlashMap()
                .get("inviteUrl");
        mvc.perform(post("/invite/" + url.substring(url.lastIndexOf('/') + 1))
                .cookie(who)
                .with(csrf()));
    }

    private void comment(Cookie who, long projectId, long refId, String text, boolean privateItem) throws Exception {
        mvc.perform(post("/projects/" + projectId + "/references/" + refId + "/knowledge")
                .cookie(who)
                .with(csrf())
                .header("HX-Request", "true")
                .param("type", "COMMENT")
                .param("text", text)
                .param("privateItem", String.valueOf(privateItem)));
    }

    private void uploadPdf(Cookie who, long projectId, long refId, String name, boolean shared) throws Exception {
        mvc.perform(multipart("/projects/" + projectId + "/references/" + refId + "/attachments")
                .file(new MockMultipartFile(
                        "files",
                        name,
                        "application/pdf",
                        ("%PDF-1.4\n" + name + "\n%%EOF\n").getBytes(StandardCharsets.ISO_8859_1)))
                .param("shared", String.valueOf(shared))
                .cookie(who)
                .with(csrf()));
    }

    @Test
    void changeNameAndPassword() throws Exception {
        mvc.perform(post("/account/name").cookie(anna).with(csrf()).param("displayName", "Anna Berger"))
                .andExpect(flash().attribute("message", "Name gespeichert."));
        assertThat(jdbc.sql("SELECT display_name FROM app_user WHERE email = 'anna@example.com'")
                        .query(String.class)
                        .single())
                .isEqualTo("Anna Berger");

        Cookie otherDevice = login("anna@example.com", PASSWORD);
        mvc.perform(post("/account/password")
                        .cookie(anna)
                        .with(csrf())
                        .param("currentPassword", "wrong-password-123")
                        .param("newPassword", NEW_PASSWORD)
                        .param("newPasswordConfirm", NEW_PASSWORD))
                .andExpect(flash().attribute("accountError", "Das Passwort ist falsch."));
        mvc.perform(post("/account/password")
                        .cookie(anna)
                        .with(csrf())
                        .param("currentPassword", PASSWORD)
                        .param("newPassword", "zu-kurz")
                        .param("newPasswordConfirm", "zu-kurz"))
                .andExpect(flash().attribute("accountError", containsString("12 bis 128")));
        mvc.perform(post("/account/password")
                        .cookie(anna)
                        .with(csrf())
                        .param("currentPassword", PASSWORD)
                        .param("newPassword", NEW_PASSWORD)
                        .param("newPasswordConfirm", NEW_PASSWORD))
                .andExpect(flash().attribute("message", containsString("Passwort geändert")));

        assertThat(loggedIn(anna)).as("current session stays").isTrue();
        assertThat(loggedIn(otherDevice)).as("other sessions end").isFalse();
        mvc.perform(formLogin("/login")
                        .userParameter("email")
                        .user("anna@example.com")
                        .password(PASSWORD))
                .andExpect(redirectedUrl("/login?error"));
        mvc.perform(formLogin("/login")
                        .userParameter("email")
                        .user("anna@example.com")
                        .password(NEW_PASSWORD))
                .andExpect(redirectedUrl("/dashboard"));
    }

    @Test
    void changeEmailRequiresPasswordAndAFreeAddress() throws Exception {
        mvc.perform(post("/account/email")
                        .cookie(anna)
                        .with(csrf())
                        .param("password", PASSWORD)
                        .param("newEmail", "ADMIN@example.com"))
                .andExpect(flash().attribute("accountError", "Diese E-Mail-Adresse ist bereits registriert."));
        mvc.perform(post("/account/email")
                        .cookie(anna)
                        .with(csrf())
                        .param("password", "wrong-password-123")
                        .param("newEmail", "anna.neu@example.com"))
                .andExpect(flash().attribute("accountError", "Das Passwort ist falsch."));
        mvc.perform(post("/account/email")
                        .cookie(anna)
                        .with(csrf())
                        .param("password", PASSWORD)
                        .param("newEmail", " Anna.Neu@Example.com "))
                .andExpect(redirectedUrl("/login?emailChanged"));
        assertThat(loggedIn(anna)).isFalse();
        mvc.perform(formLogin("/login")
                        .userParameter("email")
                        .user("anna.neu@example.com")
                        .password(PASSWORD))
                .andExpect(redirectedUrl("/dashboard"));
    }

    @Test
    void exportContainsAllProjectsAndOnlyVisibleData() throws Exception {
        long own = createProject(anna, "Masterarbeit: KI & Recht");
        long ref = createReference(anna, own, "Eigener Titel", "10.1000/own");
        comment(anna, own, ref, "Annas Notiz", true);
        uploadPdf(anna, own, ref, "anna.pdf", false);
        Cookie ben = registerAndLogin("ben@example.com", "Ben");
        long shared = createProject(ben, "Gruppenarbeit");
        long benRef = createReference(ben, shared, "Bens Titel", "10.1000/ben");
        comment(ben, shared, benRef, "Bens private Notiz", true);
        uploadPdf(ben, shared, benRef, "ben-privat.pdf", false);
        uploadPdf(ben, shared, benRef, "ben-geteilt.pdf", true);
        invite(ben, shared, anna);

        byte[] zip = mvc.perform(get("/account/export.zip").cookie(anna))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        Map<String, String> entries = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                entries.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.ISO_8859_1));
            }
        }
        String ownFolder = "masterarbeit-ki-recht-" + own;
        String sharedFolder = "gruppenarbeit-" + shared;
        assertThat(entries)
                .containsKeys(
                        "LIESMICH.txt",
                        "konto.md",
                        ownFolder + "/literatur.bib",
                        ownFolder + "/literatur.ris",
                        ownFolder + "/wissen.md",
                        sharedFolder + "/literatur.bib");
        assertThat(new String(entries.get("konto.md").getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8))
                .contains("anna@example.com");
        assertThat(entries.get(ownFolder + "/literatur.bib")).contains("Eigener Titel");
        assertThat(entries.keySet()).anyMatch(k -> k.startsWith(ownFolder + "/pdfs/") && k.endsWith("anna.pdf"));
        assertThat(entries.keySet()).anyMatch(k -> k.endsWith("ben-geteilt.pdf"));
        assertThat(entries.keySet()).noneMatch(k -> k.endsWith("ben-privat.pdf"));
        assertThat(entries.get(sharedFolder + "/wissen.md")).doesNotContain("Bens private Notiz");
    }

    @Test
    void deleteAccountRemovesAllPersonalDataButKeepsSharedProjects() throws Exception {
        long own = createProject(anna, "Nur meins");
        long ownRef = createReference(anna, own, "Titel A", "10.1000/a");
        uploadPdf(anna, own, ownRef, "a.pdf", false);
        Cookie ben = registerAndLogin("ben@example.com", "Ben");
        long shared = createProject(ben, "Bens Projekt");
        long benRef = createReference(ben, shared, "Titel B", "10.1000/b");
        invite(ben, shared, anna);
        comment(anna, shared, benRef, "Annas gemeinsame Notiz", false);
        comment(anna, shared, benRef, "Annas private Notiz", true);
        uploadPdf(anna, shared, benRef, "anna-privat.pdf", false);
        uploadPdf(anna, shared, benRef, "anna-geteilt.pdf", true);
        long annaRefInShared = createReference(anna, shared, "Von Anna in Bens Projekt", "10.1000/c");
        long annaId = userId("anna@example.com");
        Cookie annaWord = login("anna@example.com", PASSWORD);

        mvc.perform(post("/account/delete").cookie(anna).with(csrf()).param("password", PASSWORD))
                .andExpect(flash().attribute("accountError", containsString("bestätige")));
        mvc.perform(post("/account/delete")
                        .cookie(anna)
                        .with(csrf())
                        .param("password", "wrong-password-123")
                        .param("confirm", "true"))
                .andExpect(flash().attribute("accountError", "Das Passwort ist falsch."));
        mvc.perform(post("/account/delete")
                        .cookie(anna)
                        .with(csrf())
                        .param("password", PASSWORD)
                        .param("confirm", "true"))
                .andExpect(redirectedUrl("/login?accountDeleted"));

        // no personal data of Anna left
        assertThat(count("SELECT count(*) FROM app_user WHERE id = " + annaId)).isZero();
        assertThat(count("SELECT count(*) FROM project_member WHERE user_id = " + annaId))
                .isZero();
        assertThat(count("SELECT count(*) FROM spring_session WHERE principal_name = 'anna@example.com'"))
                .isZero();
        assertThat(count("SELECT count(*) FROM project WHERE id = " + own)).isZero();
        assertThat(count("SELECT count(*) FROM reference_entry WHERE project_id = " + own))
                .isZero();
        for (String col : List.of(
                "project.created_by",
                "reference_entry.created_by",
                "reference_entry.updated_by",
                "knowledge_item.created_by",
                "knowledge_item.updated_by",
                "reference_attachment.uploaded_by",
                "project_invitation.created_by",
                "password_reset_token.user_id")) {
            String[] t = col.split("\\.");
            assertThat(count("SELECT count(*) FROM " + t[0] + " WHERE " + t[1] + " = " + annaId))
                    .as(col)
                    .isZero();
        }
        assertThat(count("SELECT count(*) FROM knowledge_item WHERE text = 'Annas private Notiz'"))
                .isZero();
        assertThat(count("SELECT count(*) FROM reference_attachment WHERE file_name = 'anna-privat.pdf'"))
                .isZero();
        // Ben's project is untouched (shared content stays, without author)
        assertThat(count("SELECT count(*) FROM project WHERE id = " + shared)).isOne();
        assertThat(count("SELECT count(*) FROM reference_entry WHERE id IN (" + benRef + "," + annaRefInShared + ")"))
                .isEqualTo(2);
        assertThat(count("SELECT count(*) FROM knowledge_item WHERE text = 'Annas gemeinsame Notiz'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM reference_attachment WHERE file_name = 'anna-geteilt.pdf'"))
                .isOne();
        assertThat(loggedIn(anna)).isFalse();
        assertThat(loggedIn(annaWord)).isFalse();
        mvc.perform(get("/projects/" + shared + "/references/" + benRef).cookie(ben))
                .andExpect(status().isOk());
    }

    @Test
    void onlyOwnerOfASharedProjectMustHandOverFirst() throws Exception {
        long shared = createProject(anna, "Hausarbeit");
        Cookie ben = registerAndLogin("ben@example.com", "Ben");
        invite(anna, shared, ben);

        mvc.perform(get("/account").cookie(anna)).andExpect(content().string(containsString("Hausarbeit")));
        mvc.perform(post("/account/delete")
                        .cookie(anna)
                        .with(csrf())
                        .param("password", PASSWORD)
                        .param("confirm", "true"))
                .andExpect(flash().attribute("accountError", containsString("einziger Eigentümer")));
        assertThat(count("SELECT count(*) FROM app_user WHERE email = 'anna@example.com'"))
                .isOne();

        // after making Ben owner as well, Anna can go – the project stays with Ben
        mvc.perform(post("/projects/" + shared + "/members/" + userId("ben@example.com") + "/role")
                .cookie(anna)
                .with(csrf())
                .param("role", "OWNER"));
        mvc.perform(post("/account/delete")
                        .cookie(anna)
                        .with(csrf())
                        .param("password", PASSWORD)
                        .param("confirm", "true"))
                .andExpect(redirectedUrl("/login?accountDeleted"));
        assertThat(count("SELECT count(*) FROM project WHERE id = " + shared)).isOne();
    }

    @Test
    void theOnlyAdminCannotDeleteTheAccount() throws Exception {
        mvc.perform(post("/account/delete")
                        .cookie(admin)
                        .with(csrf())
                        .param("password", PASSWORD)
                        .param("confirm", "true"))
                .andExpect(flash().attribute("accountError", containsString("einzige Admin")));
    }

    @Test
    void adminResetLinkWorksOnceAndOnlyForOneDay() throws Exception {
        long annaId = userId("anna@example.com");
        mvc.perform(post("/admin/users/" + annaId + "/reset-link").cookie(anna).with(csrf()))
                .andExpect(status().isForbidden());
        String link = (String) mvc.perform(post("/admin/users/" + annaId + "/reset-link")
                        .cookie(admin)
                        .with(csrf()))
                .andReturn()
                .getFlashMap()
                .get("resetLink");
        String path = link.substring(link.indexOf("/reset-password/"));
        // token is not stored in clear text
        assertThat(count("SELECT count(*) FROM password_reset_token WHERE token_hash = '"
                        + path.substring(path.lastIndexOf('/') + 1) + "'"))
                .isZero();

        mvc.perform(get(path)).andExpect(content().string(containsString("Neues Passwort festlegen")));
        mvc.perform(post(path)
                        .with(csrf())
                        .param("newPassword", NEW_PASSWORD)
                        .param("newPasswordConfirm", NEW_PASSWORD))
                .andExpect(redirectedUrl("/login?passwordReset"));
        assertThat(loggedIn(anna)).as("old sessions end").isFalse();
        mvc.perform(formLogin("/login")
                        .userParameter("email")
                        .user("anna@example.com")
                        .password(NEW_PASSWORD))
                .andExpect(redirectedUrl("/dashboard"));
        // second use fails
        mvc.perform(post(path)
                        .with(csrf())
                        .param("newPassword", "another-password-99")
                        .param("newPasswordConfirm", "another-password-99"))
                .andExpect(content().string(containsString("ungültig, abgelaufen oder wurde schon benutzt")));

        // expired link
        String link2 = (String) mvc.perform(post("/admin/users/" + annaId + "/reset-link")
                        .cookie(admin)
                        .with(csrf()))
                .andReturn()
                .getFlashMap()
                .get("resetLink");
        jdbc.sql("UPDATE password_reset_token SET expires_at = now() - interval '1 minute' WHERE used_at IS NULL")
                .update();
        mvc.perform(get(link2.substring(link2.indexOf("/reset-password/"))))
                .andExpect(content().string(containsString("ungültig, abgelaufen")));
    }

    @Test
    void lockedUsersAreLoggedOutAndCannotLogIn() throws Exception {
        long annaId = userId("anna@example.com");
        mvc.perform(post("/admin/users/" + annaId + "/enabled")
                        .cookie(admin)
                        .with(csrf())
                        .param("enabled", "false"))
                .andExpect(flash().attribute("message", containsString("gesperrt")));
        assertThat(loggedIn(anna)).isFalse();
        mvc.perform(formLogin("/login")
                        .userParameter("email")
                        .user("anna@example.com")
                        .password(PASSWORD))
                .andExpect(redirectedUrl("/login?error"));
        mvc.perform(post("/admin/users/" + userId("admin@example.com") + "/enabled")
                        .cookie(admin)
                        .with(csrf())
                        .param("enabled", "false"))
                .andExpect(flash().attribute("error", containsString("nicht selbst sperren")));

        mvc.perform(post("/admin/users/" + annaId + "/enabled")
                .cookie(admin)
                .with(csrf())
                .param("enabled", "true"));
        mvc.perform(formLogin("/login")
                        .userParameter("email")
                        .user("anna@example.com")
                        .password(PASSWORD))
                .andExpect(redirectedUrl("/dashboard"));
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }
}
