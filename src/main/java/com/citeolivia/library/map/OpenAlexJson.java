package com.citeolivia.library.map;

import com.citeolivia.library.Contributor;
import com.citeolivia.library.ContributorRole;
import com.citeolivia.library.ReferenceDraft;
import com.citeolivia.library.ReferenceType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Parses OpenAlex API responses. No network access. */
final class OpenAlexJson {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private OpenAlexJson() {}

    /** Works of a list response ({@code {"results": [...]}}) or a single work. */
    static List<OpenAlexWork> works(String json) {
        JsonNode root = JSON.readTree(json);
        List<OpenAlexWork> result = new ArrayList<>();
        if (root.has("results")) {
            for (JsonNode w : root.path("results").values()) {
                work(w).ifPresent(result::add);
            }
        } else {
            work(root).ifPresent(result::add);
        }
        return result;
    }

    static Optional<OpenAlexWork> work(JsonNode w) {
        String id = shortId(text(w.path("id")));
        if (id == null) {
            return Optional.empty();
        }
        List<String> refs = null;
        if (w.has("referenced_works")) {
            refs = new ArrayList<>();
            for (JsonNode r : w.path("referenced_works").values()) {
                String rid = shortId(r.asString(""));
                if (rid != null) {
                    refs.add(rid);
                }
            }
        }
        JsonNode year = w.path("publication_year");
        return Optional.of(new OpenAlexWork(
                id,
                normalizeDoi(text(w.path("doi"))),
                text(w.path("title")),
                year.isMissingNode() || year.isNull() ? null : year.asInt(),
                w.path("cited_by_count").asInt(0),
                refs));
    }

    /** Bibliographic draft from a single OpenAlex work – fallback when Crossref does not know a DOI. */
    static Optional<ReferenceDraft> draft(String json) {
        List<JsonNode> nodes = new ArrayList<>();
        JsonNode root = JSON.readTree(json);
        if (root.has("results")) {
            root.path("results").values().forEach(nodes::add);
        } else {
            nodes.add(root);
        }
        if (nodes.isEmpty() || text(nodes.get(0).path("title")) == null) {
            return Optional.empty();
        }
        JsonNode w = nodes.get(0);
        ReferenceDraft d = new ReferenceDraft();
        String type = w.path("type").asString("");
        String container = text(w.path("primary_location").path("source").path("display_name"));
        d.setType(
                switch (type) {
                    case "book" -> ReferenceType.BOOK;
                    case "book-chapter" -> ReferenceType.BOOK_CHAPTER;
                    case "dissertation" -> ReferenceType.THESIS;
                    case "report", "preprint" -> ReferenceType.REPORT;
                    default -> ReferenceType.JOURNAL_ARTICLE;
                });
        d.setTitle(text(w.path("title")));
        JsonNode year = w.path("publication_year");
        d.setYear(year.isMissingNode() || year.isNull() ? null : String.valueOf(year.asInt()));
        d.setDoi(normalizeDoi(text(w.path("doi"))));
        if ("preprint".equals(type)) {
            d.setGenre("Preprint");
            d.setPublisher(container);
        } else if (d.getType() == ReferenceType.JOURNAL_ARTICLE || d.getType() == ReferenceType.BOOK_CHAPTER) {
            d.setContainerTitle(container);
        }
        List<Contributor> authors = new ArrayList<>();
        for (JsonNode a : w.path("authorships").values()) {
            String name = text(a.path("author").path("display_name"));
            if (name != null) {
                int space = name.lastIndexOf(' ');
                authors.add(
                        space > 0
                                ? new Contributor(
                                        ContributorRole.AUTHOR, name.substring(space + 1), name.substring(0, space))
                                : new Contributor(ContributorRole.AUTHOR, name, null));
            }
        }
        d.setContributors(authors);
        return Optional.of(d.normalize());
    }

    /** "https://openalex.org/W123" -> "W123" */
    static String shortId(String id) {
        if (id == null) {
            return null;
        }
        String s = id.substring(id.lastIndexOf('/') + 1);
        return s.matches("W\\d{1,15}") ? s : null;
    }

    /** "https://doi.org/10.1038/Nature14539" -> "10.1038/nature14539" */
    static String normalizeDoi(String doi) {
        if (doi == null || doi.isBlank()) {
            return null;
        }
        return doi.strip().replaceFirst("(?i)^https?://(dx\\.)?doi\\.org/", "").toLowerCase(Locale.ROOT);
    }

    private static String text(JsonNode n) {
        if (n == null || n.isMissingNode() || n.isNull()) {
            return null;
        }
        String s = n.asString("");
        return s.isBlank() ? null : s.strip();
    }
}
