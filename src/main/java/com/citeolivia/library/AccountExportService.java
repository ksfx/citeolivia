package com.citeolivia.library;

import com.citeolivia.library.exchange.BibTexExporter;
import com.citeolivia.library.exchange.RisExporter;
import com.citeolivia.security.ProjectAccess;
import com.citeolivia.security.RunAsUser;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Complete export of the current user as ZIP (data portability): profile, and for every project the
 * user is a member of: BibTeX, RIS, knowledge items as Markdown and PDFs – exactly what the user may
 * see (no private items or private PDFs of others).
 */
@Service
public class AccountExportService {

    private static final Logger log = LoggerFactory.getLogger(AccountExportService.class);

    private final ProjectService projects;
    private final ReferenceService references;
    private final KnowledgeService knowledge;
    private final AttachmentService attachments;
    private final JdbcClient jdbc;
    private final RunAsUser runAs;

    AccountExportService(
            ProjectService projects,
            ReferenceService references,
            KnowledgeService knowledge,
            AttachmentService attachments,
            JdbcClient jdbc,
            RunAsUser runAs) {
        this.runAs = runAs;
        this.projects = projects;
        this.references = references;
        this.knowledge = knowledge;
        this.attachments = attachments;
        this.jdbc = jdbc;
    }

    /**
     * Data copy for a user who withdrew the contract (account locked, deleted after 30 days): handed out
     * by an administrator, with exactly the content the user would get from the account page.
     */
    @PreAuthorize("hasAuthority('users:manage')")
    public void writeZipForWithdrawnUser(long userId, OutputStream out) throws IOException {
        boolean withdrawn = jdbc.sql("SELECT EXISTS (SELECT 1 FROM contract_withdrawal WHERE user_id = :u)")
                .param("u", userId)
                .query(Boolean.class)
                .single();
        if (!withdrawn) {
            throw new AccessDeniedException("Datenkopien gibt es über den Admin nur nach einem Widerruf.");
        }
        log.info("Admin {} exports the data of withdrawn account {}", ProjectAccess.requireCurrentUserId(), userId);
        try {
            runAs.call(userId, () -> {
                writeZip(out);
                return null;
            });
        } catch (IOException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @PreAuthorize("hasAuthority('library:use')")
    public void writeZip(OutputStream out) throws IOException {
        long me = ProjectAccess.requireCurrentUserId();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            put(zip, "LIESMICH.txt", readme());
            put(zip, "konto.md", profile(me));
            Set<String> folders = new HashSet<>();
            for (ProjectService.ProjectOverview overview : projects.list(me)) {
                Project p = overview.project();
                String folder = unique(folders, slug(p.getName()) + "-" + p.getId());
                List<Reference> refs = references.all(p.getId());
                put(zip, folder + "/literatur.bib", BibTexExporter.export(refs));
                put(zip, folder + "/literatur.ris", RisExporter.export(refs));
                put(zip, folder + "/wissen.md", knowledge.organizerMarkdown(p.getId()));
                Map<Long, Reference> byId =
                        refs.stream().collect(Collectors.toMap(Reference::getId, Function.identity()));
                Set<String> files = new HashSet<>();
                for (AttachmentInfo a : attachments.listForProject(p.getId())) {
                    Reference r = byId.get(a.referenceEntryId());
                    String prefix = r == null ? "" : r.getCitationKey() + "_";
                    String name = unique(files, prefix + safeFile(a.fileName()));
                    zip.putNextEntry(new ZipEntry(folder + "/pdfs/" + name));
                    zip.write(attachments.content(p.getId(), a.id()).data());
                    zip.closeEntry();
                }
            }
        }
    }

    private String profile(long me) {
        record Row(String email, String name, java.time.Instant created) {}
        Row u = jdbc.sql("SELECT email, display_name, created_at FROM app_user WHERE id = :id")
                .param("id", me)
                .query((rs, n) -> new Row(
                        rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant()))
                .single();
        StringBuilder md = new StringBuilder("# Dein CiteOlivia-Konto\n\n");
        md.append("- E-Mail: ").append(u.email()).append('\n');
        md.append("- Name: ").append(u.name()).append('\n');
        md.append("- Registriert am: ")
                .append(DateTimeFormatter.ISO_LOCAL_DATE.format(u.created().atZone(java.time.ZoneId.systemDefault())))
                .append("\n\n## Projekte\n\n");
        for (ProjectService.ProjectOverview o : projects.list(me)) {
            md.append("- ")
                    .append(o.project().getName())
                    .append(" (Rolle: ")
                    .append(o.role().getLabel())
                    .append(", ")
                    .append(o.references())
                    .append(" Titel)\n");
        }
        return md.toString();
    }

    private static String readme() {
        return """
                CiteOlivia – Export deiner Daten

                konto.md                 deine Kontodaten und Projekte
                <projekt>/literatur.bib  alle Titel als BibTeX (z. B. für LaTeX, Zotero)
                <projekt>/literatur.ris  alle Titel als RIS (z. B. für Citavi, Zotero, EndNote)
                <projekt>/wissen.md      Wissenselemente nach Gliederung
                <projekt>/pdfs/          PDF-Dateien, die du sehen darfst

                Enthalten sind alle Projekte, in denen du Mitglied bist, so wie du sie in CiteOlivia siehst.
                Private Notizen und private PDFs anderer Mitglieder sind nicht enthalten.
                """;
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    /** "Masterarbeit: KI & Recht" -> "masterarbeit-ki-recht" */
    static String slug(String name) {
        String s = Normalizer.normalize(
                        name.toLowerCase(Locale.ROOT)
                                .replace("ä", "ae")
                                .replace("ö", "oe")
                                .replace("ü", "ue")
                                .replace("ß", "ss"),
                        Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        s = s.length() > 50 ? s.substring(0, 50).replaceAll("-+$", "") : s;
        return s.isEmpty() ? "projekt" : s;
    }

    private static String safeFile(String name) {
        String n = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip();
        return n.isEmpty() ? "dokument.pdf" : n;
    }

    private static String unique(Set<String> used, String name) {
        String candidate = name;
        int i = 2;
        while (!used.add(candidate)) {
            int dot = name.lastIndexOf('.');
            candidate = dot > 0 ? name.substring(0, dot) + "-" + i + name.substring(dot) : name + "-" + i;
            i++;
        }
        return candidate;
    }
}
