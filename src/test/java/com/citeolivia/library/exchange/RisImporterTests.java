package com.citeolivia.library.exchange;

import static org.assertj.core.api.Assertions.assertThat;

import com.citeolivia.library.ContributorRole;
import com.citeolivia.library.ReferenceDraft;
import com.citeolivia.library.ReferenceType;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * RIS import with sample files in the style of Citavi (UTF-8 with BOM), Zotero (continuation lines,
 * DA dates) and EndNote (Windows-1252, CRLF, page range in SP). The samples are reconstructed from the
 * format conventions of these programs, not original exports.
 */
class RisImporterTests {

    private static String load(String name) throws IOException {
        try (InputStream in = RisImporterTests.class.getResourceAsStream("/ris/" + name)) {
            return RisImporter.decode(in.readAllBytes());
        }
    }

    @Test
    void citaviStyle() throws IOException {
        String ris = load("citavi-style.ris");
        assertThat(RisImporter.looksLikeRis(ris)).isTrue();
        RisImporter.Result r = RisImporter.parse(ris);
        assertThat(r.problems()).isEmpty();
        List<ReferenceDraft> d =
                r.entries().stream().map(RisImporter.Entry::draft).toList();
        assertThat(d).hasSize(4);

        ReferenceDraft book = d.get(0);
        assertThat(book.getType()).isEqualTo(ReferenceType.BOOK);
        assertThat(book.getTitle()).isEqualTo("Keine Angst vor dem leeren Blatt");
        assertThat(book.getSubtitle()).isEqualTo("Ohne Schreibblockaden durchs Studium");
        assertThat(book.getEdition()).isEqualTo("12");
        assertThat(book.getIsbn()).isEqualTo("978-3-593-38389-2");
        assertThat(book.getKeywords()).isEqualTo("Schreiben, Studium");

        ReferenceDraft chapter = d.get(1);
        assertThat(chapter.getType()).isEqualTo(ReferenceType.BOOK_CHAPTER);
        assertThat(chapter.getContainerTitle()).isEqualTo("Handbuch Methoden der empirischen Sozialforschung");
        assertThat(chapter.getPages()).isEqualTo("633-648");
        assertThat(chapter.editors()).extracting(c -> c.lastName()).containsExactly("Baur", "Blasius");
        assertThat(chapter.getDoi()).isEqualTo("10.1007/978-3-658-21308-4_42");

        assertThat(d.get(2).getType()).isEqualTo(ReferenceType.THESIS);
        assertThat(d.get(2).getGenre()).isEqualTo("Masterarbeit");
        assertThat(d.get(2).getPublisher()).isEqualTo("Universität Hamburg");

        ReferenceDraft web = d.get(3);
        assertThat(web.getType()).isEqualTo(ReferenceType.WEB_PAGE);
        assertThat(web.getAccessedOn()).isEqualTo(LocalDate.of(2024, 5, 3));
        assertThat(web.authors()).singleElement().satisfies(c -> {
            assertThat(c.lastName()).isEqualTo("Statistisches Bundesamt");
            assertThat(c.firstName()).isNull();
        });
    }

    @Test
    void zoteroStyle() throws IOException {
        RisImporter.Result r = RisImporter.parse(load("zotero-style.ris"));
        assertThat(r.entries()).hasSize(2);
        ReferenceDraft a = r.entries().get(0).draft();
        assertThat(a.getType()).isEqualTo(ReferenceType.JOURNAL_ARTICLE);
        assertThat(a.getContainerTitle()).isEqualTo("Nature");
        assertThat(a.getYear()).isEqualTo("2015");
        assertThat(a.getPages()).isEqualTo("436-444");
        assertThat(a.getIsbn()).as("ISSN is not an ISBN").isNull();
        assertThat(a.getAbstractText()).endsWith("multiple levels of abstraction.");
        assertThat(a.getAccessedOn()).isEqualTo(LocalDate.of(2024, 5, 3));
        assertThat(a.authors()).hasSize(3).allMatch(c -> c.role() == ContributorRole.AUTHOR);
        assertThat(r.entries().get(1).draft().getType()).isEqualTo(ReferenceType.CONFERENCE_PAPER);
        assertThat(r.entries().get(1).draft().getDoi()).isEqualTo("10.1109/CVPR.2016.90");
    }

    @Test
    void endnoteStyleWindows1252() throws IOException {
        RisImporter.Result r = RisImporter.parse(load("endnote-style-cp1252.ris"));
        assertThat(r.entries()).hasSize(2);
        assertThat(r.problems()).singleElement().asString().contains("keinen Titel");
        ReferenceDraft a = r.entries().get(0).draft();
        assertThat(a.getTitle()).isEqualTo("Größere Stichproben in der Sozialforschung");
        assertThat(a.authors().get(0).lastName()).isEqualTo("Müller");
        assertThat(a.getContainerTitle()).isEqualTo("Zeitschrift für Soziologie");
        assertThat(a.getPages()).isEqualTo("101-118");
        ReferenceDraft report = r.entries().get(1).draft();
        assertThat(report.getType()).isEqualTo(ReferenceType.REPORT);
        assertThat(report.getGenre()).isEqualTo("Arbeitspapier Nr. 12");
    }

    @Test
    void roundTripWithOwnExport() {
        String bib =
                "TY  - BOOK\r\nID  - kruse2007\r\nAU  - Kruse, Otto\r\nTI  - Titel: Untertitel\r\nPY  - 2007\r\nER  - \r\n";
        RisImporter.Result r = RisImporter.parse(bib);
        assertThat(r.entries().get(0).key()).isEqualTo("kruse2007");
        assertThat(RisImporter.looksLikeRis("@book{x, title={y}}")).isFalse();
    }
}
