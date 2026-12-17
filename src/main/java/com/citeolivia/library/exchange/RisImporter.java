package com.citeolivia.library.exchange;

import com.citeolivia.library.Contributor;
import com.citeolivia.library.ContributorRole;
import com.citeolivia.library.ReferenceDraft;
import com.citeolivia.library.ReferenceType;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * RIS import (Citavi, Zotero, EndNote, Mendeley …). Tolerant: tags in any order, repeated tags (AU,
 * KW), continuation lines, page ranges in SP alone (EndNote), dates as "2019", "2019/05//" or
 * "03.05.2024". Wissenselemente, groups and Word citations are not part of RIS and therefore not
 * imported.
 */
public final class RisImporter {

    /** Parsed entry: the draft plus the RIS id (used as citation key if valid and free). */
    public record Entry(String key, ReferenceDraft draft) {}

    public record Result(List<Entry> entries, List<String> problems) {}

    private static final Pattern TAG = Pattern.compile("^([A-Z][A-Z0-9])  ?-(?: (.*))?$");
    private static final Pattern YEAR = Pattern.compile("(\\d{4})");
    private static final Pattern ISO_DATE = Pattern.compile("(\\d{4})[/-](\\d{1,2})[/-](\\d{1,2})");
    private static final Pattern GERMAN_DATE = Pattern.compile("(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})");

    private RisImporter() {}

    /** Whether the text looks like RIS (first tag line is TY). */
    public static boolean looksLikeRis(String text) {
        for (String line : text.lines().limit(50).toList()) {
            String l = line.strip();
            if (!l.isEmpty()) {
                return l.replace("﻿", "").matches("^TY  ?- .*");
            }
        }
        return false;
    }

    /** UTF-8 (with or without BOM); falls back to Windows-1252 for older EndNote exports. */
    public static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString()
                    .replace("﻿", "");
        } catch (CharacterCodingException e) {
            return new String(bytes, Charset.forName("windows-1252"));
        }
    }

    public static Result parse(String ris) {
        List<Entry> entries = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        Map<String, List<String>> fields = null;
        String lastTag = null;
        int number = 0;
        for (String raw : (ris == null ? "" : ris.replace("﻿", "")).split("\\R")) {
            Matcher m = TAG.matcher(raw.stripTrailing());
            if (m.matches()) {
                String tag = m.group(1);
                String value = m.group(2) == null ? "" : m.group(2).strip();
                if (tag.equals("TY")) {
                    fields = new LinkedHashMap<>();
                    number++;
                } else if (fields == null) {
                    continue; // text before the first record
                }
                if (tag.equals("ER")) {
                    toEntry(fields, number, entries, problems);
                    fields = null;
                    lastTag = null;
                    continue;
                }
                fields.computeIfAbsent(tag, k -> new ArrayList<>()).add(value);
                lastTag = tag;
            } else if (fields != null && lastTag != null && !raw.isBlank()) {
                // continuation line (long abstracts, notes)
                List<String> values = fields.get(lastTag);
                values.set(values.size() - 1, values.get(values.size() - 1) + " " + raw.strip());
            }
        }
        if (fields != null) {
            toEntry(fields, number, entries, problems); // last record without ER
        }
        return new Result(entries, problems);
    }

    private static void toEntry(Map<String, List<String>> f, int number, List<Entry> entries, List<String> problems) {
        String type = first(f, "TY");
        ReferenceDraft d = new ReferenceDraft();
        d.setType(type(type, f));
        String title = first(f, "TI", "T1", "CT", "BT");
        if (title == null && d.getType() == ReferenceType.BOOK_CHAPTER) {
            title = first(f, "T2");
        }
        if (title == null) {
            problems.add("Eintrag " + number + " (" + (type == null ? "ohne Typ" : type) + ") hat keinen Titel.");
            return;
        }
        d.setTitle(title);
        d.setSubtitle(first(f, "ST"));
        String container = switch (d.getType()) {
            case JOURNAL_ARTICLE -> first(f, "T2", "JO", "JF", "JA", "J2");
            case BOOK_CHAPTER, CONFERENCE_PAPER -> first(f, "T2", "BT", "J2");
            case WEB_PAGE -> first(f, "T2");
            default -> null;
        };
        d.setContainerTitle(container);
        d.setYear(year(first(f, "PY", "Y1", "DA")));
        d.setPublisher(first(f, "PB"));
        d.setPlace(first(f, "CY", "PP"));
        d.setEdition(first(f, "ET"));
        d.setSeries(first(f, "T3"));
        d.setVolume(first(f, "VL"));
        d.setIssue(first(f, "IS", "CP"));
        d.setPages(pages(first(f, "SP"), first(f, "EP")));
        if (d.getType() == ReferenceType.THESIS || d.getType() == ReferenceType.REPORT) {
            d.setGenre(first(f, "M3"));
        }
        for (String sn : f.getOrDefault("SN", List.of())) {
            String isbn = isbn(sn);
            if (isbn != null) {
                d.setIsbn(isbn);
                break;
            }
        }
        d.setDoi(doi(first(f, "DO")));
        if (d.getDoi() == null) {
            d.setDoi(doiFromUrl(first(f, "UR", "L2")));
        }
        d.setUrl(first(f, "UR", "L2"));
        d.setAccessedOn(date(first(f, "Y2")));
        d.setAbstractText(first(f, "AB", "N2"));
        List<String> keywords = f.getOrDefault("KW", List.of());
        d.setKeywords(keywords.isEmpty() ? null : String.join(", ", keywords));
        d.setNotes(first(f, "N1"));

        List<Contributor> people = new ArrayList<>();
        for (String tag : List.of("AU", "A1")) {
            for (String n : f.getOrDefault(tag, List.of())) {
                person(n, ContributorRole.AUTHOR).ifPresent(people::add);
            }
        }
        for (String tag : List.of("A2", "ED", "A3")) {
            for (String n : f.getOrDefault(tag, List.of())) {
                // A2 is the series editor for books; editors matter for edited books, chapters, proceedings
                if (tag.equals("A3") && d.getType() != ReferenceType.EDITED_BOOK) {
                    continue;
                }
                person(n, ContributorRole.EDITOR).ifPresent(people::add);
            }
        }
        if (d.getType() == ReferenceType.EDITED_BOOK
                && people.stream().noneMatch(c -> c.role() == ContributorRole.EDITOR)) {
            // some programs put the editors of an edited book into AU
            people = people.stream()
                    .map(c -> new Contributor(ContributorRole.EDITOR, c.lastName(), c.firstName()))
                    .toList();
        }
        d.setContributors(new ArrayList<>(people));
        if (d.getType() == ReferenceType.THESIS && d.getGenre() == null) {
            d.setGenre("Hochschulschrift");
        }
        entries.add(new Entry(first(f, "ID"), d.normalize()));
    }

    static ReferenceType type(String ty, Map<String, List<String>> f) {
        if (ty == null) {
            return ReferenceType.BOOK;
        }
        return switch (ty.toUpperCase()) {
            case "BOOK", "EBOOK", "CLASSIC", "MANSCPT" -> ReferenceType.BOOK;
            case "EDBOOK" -> ReferenceType.EDITED_BOOK;
            case "CHAP", "ECHAP", "DICT", "ENCYC" -> ReferenceType.BOOK_CHAPTER;
            case "JOUR", "EJOUR", "JFULL", "MGZN", "NEWS", "INPR", "ABST" -> ReferenceType.JOURNAL_ARTICLE;
            case "CPAPER", "CONF" -> ReferenceType.CONFERENCE_PAPER;
            case "THES" -> ReferenceType.THESIS;
            case "RPRT", "GOVDOC", "STAND", "PAMP", "UNPB", "GRANT" -> ReferenceType.REPORT;
            case "ELEC", "WEB", "BLOG", "DBASE", "DATA", "ICOMM" -> ReferenceType.WEB_PAGE;
            default -> f.containsKey("UR") && !f.containsKey("PB") ? ReferenceType.WEB_PAGE : ReferenceType.BOOK;
        };
    }

    /** "Müller, Anna" | "Müller, A." | "Anna Müller" | "Statistisches Bundesamt" (organisation, no comma). */
    static java.util.Optional<Contributor> person(String raw, ContributorRole role) {
        String n = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        if (n.isEmpty()) {
            return java.util.Optional.empty();
        }
        int comma = n.indexOf(',');
        if (comma > 0) {
            String rest = n.substring(comma + 1).strip();
            // "Müller, Anna, Jr." -> keep the suffix out of the first name
            int second = rest.indexOf(',');
            String first = second > 0 ? rest.substring(0, second).strip() : rest;
            return java.util.Optional.of(
                    new Contributor(role, n.substring(0, comma).strip(), first.isEmpty() ? null : first));
        }
        return java.util.Optional.of(new Contributor(role, n, null));
    }

    private static String first(Map<String, List<String>> f, String... tags) {
        for (String t : tags) {
            if (t == null) {
                continue;
            }
            for (String v : f.getOrDefault(t, List.of())) {
                if (v != null && !v.isBlank()) {
                    return v.strip();
                }
            }
        }
        return null;
    }

    private static String year(String date) {
        if (date == null) {
            return null;
        }
        Matcher m = YEAR.matcher(date);
        return m.find() ? m.group(1) : null;
    }

    static String pages(String sp, String ep) {
        if (sp == null) {
            return null;
        }
        if (ep == null || ep.isBlank() || sp.contains("-") || sp.contains("–")) {
            return sp.replaceAll("\\s*[-–]+\\s*", "-");
        }
        return sp + "-" + ep;
    }

    static LocalDate date(String value) {
        if (value == null) {
            return null;
        }
        try {
            Matcher iso = ISO_DATE.matcher(value);
            if (iso.find()) {
                return LocalDate.of(
                        Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)), Integer.parseInt(iso.group(3)));
            }
            Matcher de = GERMAN_DATE.matcher(value);
            if (de.find()) {
                return LocalDate.of(
                        Integer.parseInt(de.group(3)), Integer.parseInt(de.group(2)), Integer.parseInt(de.group(1)));
            }
        } catch (java.time.DateTimeException e) {
            return null;
        }
        return null;
    }

    static String isbn(String sn) {
        if (sn == null) {
            return null;
        }
        String digits =
                sn.replaceAll("(?i)^isbn[:\\s]*", "").replaceAll("[\\s-]", "").toUpperCase();
        if (digits.matches("\\d{13}") || digits.matches("\\d{9}[\\dX]")) {
            return sn.replaceAll("(?i)^isbn[:\\s]*", "").strip();
        }
        return null; // ISSN or something else
    }

    static String doi(String value) {
        if (value == null) {
            return null;
        }
        Matcher m = Pattern.compile("(10\\.\\d{4,9}/\\S+)").matcher(value);
        return m.find() ? m.group(1).replaceAll("[.,;]+$", "") : null;
    }

    private static String doiFromUrl(String url) {
        return url != null && url.toLowerCase().contains("doi.org/") ? doi(url) : null;
    }
}
