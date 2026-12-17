package com.citeolivia;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** P6: literature matrix – criteria, inline cells, knowledge items, exports, rights. */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class MatrixTests {

    private static final String PASSWORD = "correct-horse-battery";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private Cookie anna;
    private String base;
    private long refId;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.sql("TRUNCATE app_user, spring_session CASCADE").update();
        anna = registerAndLogin("anna@example.com");
        String location = mvc.perform(post("/projects")
                        .cookie(anna)
                        .with(csrf())
                        .param("name", "Matrix")
                        .param("thesisOutline", "false"))
                .andReturn()
                .getResponse()
                .getRedirectedUrl();
        base = location.replace("/references", "");
        String ref = mvc.perform(post(base + "/references")
                        .cookie(anna)
                        .with(csrf())
                        .param("draft.type", "BOOK")
                        .param("draft.title", "Qualitative Inhaltsanalyse")
                        .param("draft.year", "2019")
                        .param("authors", "Mayring, Philipp"))
                .andReturn()
                .getResponse()
                .getRedirectedUrl();
        refId = Long.parseLong(ref.substring(ref.lastIndexOf('/') + 1));
    }

    private Cookie registerAndLogin(String email) throws Exception {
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

    private long criterion(String name) {
        return jdbc.sql("SELECT id FROM matrix_criterion WHERE name = :n")
                .param("n", name)
                .query(Long.class)
                .single();
    }

    @Test
    void criteriaCellsKnowledgeAndExport() throws Exception {
        mvc.perform(post(base + "/matrix/criteria").cookie(anna).with(csrf()).param("name", "Methode"));
        mvc.perform(post(base + "/matrix/criteria").cookie(anna).with(csrf()).param("name", "Ergebnis"));
        long methode = criterion("Methode");
        long ergebnis = criterion("Ergebnis");

        mvc.perform(get(base + "/matrix/cells/" + refId + "/" + methode + "/edit")
                        .cookie(anna)
                        .header("HX-Request", "true"))
                .andExpect(content().string(containsString("textarea")));
        mvc.perform(post(base + "/matrix/cells/" + refId + "/" + methode)
                        .cookie(anna)
                        .with(csrf())
                        .header("HX-Request", "true")
                        .param("text", "Leitfadeninterviews, n = 12")
                        .param("pageRange", "45-47")
                        .param("asKnowledge", "true"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Leitfadeninterviews, n = 12")))
                .andExpect(content().string(containsString("S. 45-47")))
                .andExpect(content().string(not(containsString("<html"))));
        mvc.perform(post(base + "/matrix/cells/" + refId + "/" + ergebnis)
                .cookie(anna)
                .with(csrf())
                .param("text", "=HYPERLINK(\"x\")"));

        // knowledge item created, then updated (not duplicated) when the cell changes
        assertThat(jdbc.sql("SELECT core_statement || ': ' || text || ' / ' || page_range FROM knowledge_item")
                        .query(String.class)
                        .list())
                .containsExactly("Methode: Leitfadeninterviews, n = 12 / 45-47");
        mvc.perform(post(base + "/matrix/cells/" + refId + "/" + methode)
                .cookie(anna)
                .with(csrf())
                .param("text", "Leitfadeninterviews, n = 14")
                .param("asKnowledge", "true"));
        assertThat(jdbc.sql("SELECT text FROM knowledge_item")
                        .query(String.class)
                        .list())
                .containsExactly("Leitfadeninterviews, n = 14");

        mvc.perform(get(base + "/matrix").cookie(anna))
                .andExpect(content().string(containsString("Mayring 2019: Qualitative Inhaltsanalyse")))
                .andExpect(content().string(containsString("Leitfadeninterviews, n = 14")));
        String csv = mvc.perform(get(base + "/matrix/export.csv").cookie(anna))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(csv)
                .startsWith("﻿\"Titel\";\"Zitierschlüssel\";\"Methode\";\"Methode (Seite)\"")
                .contains("\"Leitfadeninterviews, n = 14\"")
                .contains("\"'=HYPERLINK(\"\"x\"\")\"");
        mvc.perform(get(base + "/matrix/export.md").cookie(anna))
                .andExpect(content().string(containsString("| Titel | Methode | Ergebnis |")));

        // empty text removes the cell, the knowledge item stays
        mvc.perform(post(base + "/matrix/cells/" + refId + "/" + methode)
                .cookie(anna)
                .with(csrf())
                .param("text", ""));
        assertThat(jdbc.sql("SELECT count(*) FROM matrix_cell WHERE criterion_id = " + methode)
                        .query(Long.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM knowledge_item")
                        .query(Long.class)
                        .single())
                .isOne();
        // deleting the column removes its cells
        mvc.perform(post(base + "/matrix/criteria/" + ergebnis + "/delete")
                .cookie(anna)
                .with(csrf()));
        assertThat(jdbc.sql("SELECT count(*) FROM matrix_cell")
                        .query(Long.class)
                        .single())
                .isZero();
    }

    @Test
    void readersSeeTheMatrixButCannotChangeIt() throws Exception {
        mvc.perform(post(base + "/matrix/criteria").cookie(anna).with(csrf()).param("name", "Methode"));
        long methode = criterion("Methode");
        String invite = (String) mvc.perform(post(base + "/members/invitations")
                        .cookie(anna)
                        .with(csrf())
                        .param("role", "READER"))
                .andReturn()
                .getFlashMap()
                .get("inviteUrl");
        Cookie ben = registerAndLogin("ben@example.com");
        mvc.perform(post("/invite/" + invite.substring(invite.lastIndexOf('/') + 1))
                .cookie(ben)
                .with(csrf()));

        mvc.perform(get(base + "/matrix").cookie(ben))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Kriterium hinzufügen"))));
        mvc.perform(post(base + "/matrix/criteria").cookie(ben).with(csrf()).param("name", "X"))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/matrix/cells/" + refId + "/" + methode)
                        .cookie(ben)
                        .with(csrf())
                        .param("text", "X"))
                .andExpect(status().isForbidden());
        mvc.perform(get(base + "/matrix/cells/" + refId + "/" + methode + "/edit")
                        .cookie(ben))
                .andExpect(status().isForbidden());
        mvc.perform(get(base + "/matrix/export.csv").cookie(ben)).andExpect(status().isOk());

        Cookie eve = registerAndLogin("eve@example.com");
        mvc.perform(get(base + "/matrix").cookie(eve)).andExpect(status().isForbidden());
    }
}
