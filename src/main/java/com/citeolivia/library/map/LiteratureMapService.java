package com.citeolivia.library.map;

import com.citeolivia.library.Contributor;
import com.citeolivia.library.ContributorLines;
import com.citeolivia.library.Reference;
import com.citeolivia.library.ReferenceDraft;
import com.citeolivia.library.ReferenceService;
import com.citeolivia.library.lookup.LookupService;
import com.citeolivia.security.ProjectAccess;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Literature map of a project (inspired by Litmaps): the project's references by year and citations,
 * "cites" lines between them, and suggestions = works cited by several project references that are
 * not in the project yet. Data from OpenAlex (CC0); only DOIs and OpenAlex ids are sent.
 */
@Service
public class LiteratureMapService {

    static final int MAX_SUGGESTIONS = 8;
    static final int CANDIDATES = 30;
    static final int MAX_REFERENCES = 300;

    private static final Logger log = LoggerFactory.getLogger(LiteratureMapService.class);

    private final ReferenceService references;
    private final LookupService lookup;
    private final OpenAlexCache cache;
    private final OpenAlexClient client;

    LiteratureMapService(
            ReferenceService references, LookupService lookup, OpenAlexCache cache, OpenAlexClient client) {
        this.references = references;
        this.lookup = lookup;
        this.cache = cache;
        this.client = client;
    }

    /** Outcome of taking over a suggestion. */
    public record Adoption(Status status, Long referenceId, String title) {

        public enum Status {
            CREATED,
            DUPLICATE,
            NOT_FOUND
        }
    }

    @PreAuthorize(ProjectAccess.READ)
    public LiteratureMap map(Long projectId) {
        List<Reference> all = references.all(projectId);
        Map<String, Reference> byDoi = new LinkedHashMap<>();
        for (Reference r : all) {
            String doi = OpenAlexJson.normalizeDoi(r.getDoi());
            if (doi != null && byDoi.size() < MAX_REFERENCES) {
                byDoi.putIfAbsent(doi, r);
            }
        }
        int withoutDoi = (int) all.stream()
                .filter(r -> OpenAlexJson.normalizeDoi(r.getDoi()) == null)
                .count();
        if (byDoi.isEmpty()) {
            return empty(all.size(), withoutDoi, 0, null);
        }

        Map<String, OpenAlexWork> works;
        try {
            works = cache.byDoi(byDoi.keySet());
        } catch (RuntimeException e) {
            log.info("OpenAlex not reachable: {}", e.getMessage());
            return empty(
                    all.size(),
                    withoutDoi,
                    0,
                    "OpenAlex ist gerade nicht erreichbar. Bitte versuche es später noch einmal.");
        }

        // project works by OpenAlex id
        Map<String, Reference> projectById = new LinkedHashMap<>();
        Map<String, OpenAlexWork> projectWorks = new LinkedHashMap<>();
        works.forEach((doi, w) -> {
            Reference r = byDoi.get(doi);
            // only works that belong to a project reference; two DOIs of the same work count once
            if (r != null && !projectById.containsKey(w.id())) {
                projectById.put(w.id(), r);
                projectWorks.put(w.id(), w);
            }
        });
        int notFound = byDoi.size() - projectWorks.size();

        // candidates: cited by project works, not in the project
        Map<String, Integer> counts = new HashMap<>();
        List<String[]> edges = new ArrayList<>();
        for (OpenAlexWork w : projectWorks.values()) {
            for (String cited : w.referencedWorks() == null ? List.<String>of() : w.referencedWorks()) {
                if (projectById.containsKey(cited)) {
                    edges.add(new String[] {w.id(), cited});
                } else {
                    counts.merge(cited, 1, Integer::sum);
                }
            }
        }
        List<String> candidateIds = counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(CANDIDATES)
                .map(Map.Entry::getKey)
                .toList();
        Map<String, OpenAlexWork> candidates;
        try {
            candidates = candidateIds.isEmpty() ? Map.of() : cache.byId(candidateIds);
        } catch (RuntimeException e) {
            log.info("OpenAlex not reachable (suggestions): {}", e.getMessage());
            candidates = Map.of();
        }
        List<OpenAlexWork> picked = candidates.values().stream()
                .filter(c -> c.doi() != null && !byDoi.containsKey(c.doi()))
                .sorted(Comparator.<OpenAlexWork>comparingInt(c -> counts.get(c.id()))
                        .reversed()
                        .thenComparing(
                                Comparator.comparingInt(OpenAlexWork::citedBy).reversed()))
                .limit(MAX_SUGGESTIONS)
                .toList();

        List<LiteratureMap.Suggestion> suggestions = new ArrayList<>();
        Set<String> suggestionIds = new HashSet<>();
        for (int i = 0; i < picked.size(); i++) {
            OpenAlexWork c = picked.get(i);
            suggestions.add(new LiteratureMap.Suggestion(
                    i + 1,
                    c.doi(),
                    c.title() == null ? c.doi() : c.title(),
                    c.year(),
                    c.citedBy(),
                    counts.get(c.id())));
            suggestionIds.add(c.id());
        }
        for (OpenAlexWork w : projectWorks.values()) {
            for (String cited : w.referencedWorks() == null ? List.<String>of() : w.referencedWorks()) {
                if (suggestionIds.contains(cited)) {
                    edges.add(new String[] {w.id(), cited});
                }
            }
        }

        // layout (only works with a year can be placed)
        List<MapLayout.Point> points = new ArrayList<>();
        int withoutYear = 0;
        for (OpenAlexWork w : projectWorks.values()) {
            Integer year = w.year() != null
                    ? w.year()
                    : parseYear(projectById.get(w.id()).getYear());
            if (year == null) {
                withoutYear++;
            } else {
                points.add(new MapLayout.Point(
                        w.id(), year, w.citedBy(), false, (shortLabel(projectById.get(w.id())) + " " + year).length()));
            }
        }
        for (OpenAlexWork c : picked) {
            if (c.year() != null) {
                points.add(new MapLayout.Point(c.id(), c.year(), c.citedBy(), true));
            }
        }
        MapLayout.Result layout = MapLayout.layout(points, edges);

        List<LiteratureMap.Node> nodes = new ArrayList<>();
        for (MapLayout.Placed p : layout.points()) {
            if (p.suggestion()) {
                int number = picked.indexOf(candidates.get(p.key())) + 1;
                LiteratureMap.Suggestion s = suggestions.get(number - 1);
                nodes.add(new LiteratureMap.Node(
                        null,
                        number,
                        String.valueOf(number),
                        "Vorschlag " + number + ": " + s.title() + " (" + yearText(s.year()) + ") – " + s.citedBy()
                                + " Zitationen",
                        p.x(),
                        p.y(),
                        true,
                        p.labelLeft(),
                        p.showLabel()));
            } else {
                Reference r = projectById.get(p.key());
                OpenAlexWork w = projectWorks.get(p.key());
                List<Contributor> people = r.authors().isEmpty() ? r.editors() : r.authors();
                String who =
                        people.isEmpty() ? shorten(r.getTitle()) : people.get(0).lastName();
                String year = w.year() != null ? String.valueOf(w.year()) : r.getYear();
                nodes.add(new LiteratureMap.Node(
                        r.getId(),
                        0,
                        who + " " + year,
                        (people.isEmpty() ? "" : ContributorLines.shortNames(people) + ": ") + r.getTitle() + " ("
                                + year + ") – " + w.citedBy() + " Zitationen",
                        p.x(),
                        p.y(),
                        false,
                        p.labelLeft(),
                        p.showLabel()));
            }
        }
        // suggestions first in the list so that project nodes are drawn on top
        nodes.sort(Comparator.comparing(n -> !n.suggestion()));
        return new LiteratureMap(
                nodes,
                layout.lines(),
                layout.xTicks(),
                layout.yTicks(),
                suggestions,
                all.size(),
                withoutDoi,
                notFound,
                withoutYear,
                null);
    }

    /** Takes over a work by DOI: Crossref first, OpenAlex as fallback; duplicates are detected. */
    @PreAuthorize(ProjectAccess.EDIT)
    public Adoption adopt(Long projectId, String doiInput) {
        String doi = OpenAlexJson.normalizeDoi(doiInput);
        if (doi == null || !doi.matches("10\\.\\d{4,9}/\\S+")) {
            return new Adoption(Adoption.Status.NOT_FOUND, null, null);
        }
        Optional<ReferenceDraft> draft = lookup.lookup(doi).draft();
        if (draft.isEmpty()) {
            try {
                draft = client.draftByDoi(doi);
            } catch (RuntimeException e) {
                log.info("OpenAlex draft failed: {}", e.getMessage());
            }
        }
        if (draft.isEmpty()) {
            return new Adoption(Adoption.Status.NOT_FOUND, null, null);
        }
        ReferenceDraft d = draft.get();
        if (d.getDoi() == null) {
            d.setDoi(doi);
        }
        Optional<Reference> duplicate = references.findDuplicate(projectId, d, null);
        if (duplicate.isPresent()) {
            return new Adoption(
                    Adoption.Status.DUPLICATE,
                    duplicate.get().getId(),
                    duplicate.get().getTitle());
        }
        long id = references.create(projectId, d, List.of());
        return new Adoption(Adoption.Status.CREATED, id, d.getTitle());
    }

    private static LiteratureMap empty(int total, int withoutDoi, int notFound, String error) {
        return new LiteratureMap(
                List.of(), List.of(), List.of(), List.of(), List.of(), total, withoutDoi, notFound, 0, error);
    }

    private static String shortLabel(Reference r) {
        List<Contributor> people = r.authors().isEmpty() ? r.editors() : r.authors();
        return people.isEmpty() ? shorten(r.getTitle()) : people.get(0).lastName();
    }

    private static Integer parseYear(String year) {
        if (year == null) {
            return null;
        }
        var m = java.util.regex.Pattern.compile("(\\d{4})").matcher(year);
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    private static String yearText(Integer year) {
        return year == null ? "o. J." : String.valueOf(year);
    }

    private static String shorten(String title) {
        String[] words = title.strip().split("\\s+");
        return words.length <= 2 ? title.strip() : words[0] + " " + words[1] + " …";
    }
}
