package com.citeolivia.library.map;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * PostgreSQL cache in front of {@link OpenAlexClient} (14 days). HTTP calls happen outside of
 * transactions; every write commits on its own.
 */
@Component
class OpenAlexCache {

    static final Duration TTL = Duration.ofDays(14);

    /** Upper bound for single lookups per map view (keeps the first load fast for big projects). */
    static final int MAX_SINGLE_LOOKUPS = 40;

    private final OpenAlexClient client;
    private final JdbcClient jdbc;

    OpenAlexCache(OpenAlexClient client, JdbcClient jdbc) {
        this.client = client;
        this.jdbc = jdbc;
    }

    /** Works for the given DOIs (lower case), with references. Unknown DOIs are missing in the map. */
    Map<String, OpenAlexWork> byDoi(Collection<String> dois) {
        Timestamp fresh = Timestamp.from(Instant.now().minus(TTL));
        Map<String, String> known = new HashMap<>();
        Set<String> misses = new HashSet<>();
        if (!dois.isEmpty()) {
            jdbc.sql("SELECT doi, openalex_id FROM openalex_doi WHERE doi IN (:d) AND fetched_at > :f")
                    .param("d", List.copyOf(dois))
                    .param("f", fresh)
                    .query((rs, n) -> {
                        if (rs.getString(2) == null) {
                            misses.add(rs.getString(1));
                        } else {
                            known.put(rs.getString(1), rs.getString(2));
                        }
                        return null;
                    })
                    .list();
        }
        Map<String, OpenAlexWork> cachedWorks = load(known.values(), true);
        Map<String, OpenAlexWork> result = new HashMap<>();
        List<String> toFetch = new ArrayList<>();
        for (String doi : dois) {
            OpenAlexWork w = known.containsKey(doi) ? cachedWorks.get(known.get(doi)) : null;
            if (w != null) {
                result.put(doi, w);
            } else if (!misses.contains(doi)) {
                toFetch.add(doi);
            }
        }
        if (!toFetch.isEmpty()) {
            Set<String> requested = new HashSet<>(toFetch);
            for (OpenAlexWork w : client.worksByDoi(toFetch)) {
                store(w);
                if (w.doi() != null && requested.contains(w.doi())) {
                    result.put(w.doi(), w);
                }
            }
            // not in the batch answer (e.g. merged versions with another canonical DOI): ask one by one
            int single = 0;
            for (String doi : toFetch) {
                if (!result.containsKey(doi) && single++ < MAX_SINGLE_LOOKUPS) {
                    client.workByDoi(doi).ifPresent(w -> {
                        store(w);
                        result.put(doi, w);
                    });
                }
            }
            for (String doi : toFetch) {
                OpenAlexWork w = result.get(doi);
                jdbc.sql("""
                                INSERT INTO openalex_doi (doi, openalex_id, fetched_at) VALUES (:d, :id, now())
                                ON CONFLICT (doi) DO UPDATE SET openalex_id = :id, fetched_at = now()
                                """)
                        .param("d", doi)
                        .param("id", w == null ? null : w.id())
                        .update();
            }
        }
        return result;
    }

    /** Works for OpenAlex ids (references not needed). */
    Map<String, OpenAlexWork> byId(Collection<String> ids) {
        Map<String, OpenAlexWork> result = new HashMap<>(load(ids, false));
        List<String> missing =
                ids.stream().filter(id -> !result.containsKey(id)).distinct().toList();
        if (!missing.isEmpty()) {
            for (OpenAlexWork w : client.worksById(missing)) {
                store(w);
                result.put(w.id(), w);
            }
        }
        return result;
    }

    private Map<String, OpenAlexWork> load(Collection<String> ids, boolean needReferences) {
        Map<String, OpenAlexWork> result = new HashMap<>();
        if (ids.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                        SELECT openalex_id, doi, title, publication_year, cited_by_count, referenced_works
                        FROM openalex_work WHERE openalex_id IN (:ids) AND fetched_at > :f
                        """)
                .param("ids", List.copyOf(ids))
                .param("f", Timestamp.from(Instant.now().minus(TTL)))
                .query((rs, n) -> {
                    String refs = rs.getString(6);
                    if (refs == null && needReferences) {
                        return null;
                    }
                    int year = rs.getInt(4);
                    OpenAlexWork w = new OpenAlexWork(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getString(3),
                            rs.wasNull() ? null : year,
                            rs.getInt(5),
                            refs == null ? null : refs.isBlank() ? List.of() : Arrays.asList(refs.split(" ")));
                    result.put(w.id(), w);
                    return null;
                })
                .list();
        return result;
    }

    private void store(OpenAlexWork w) {
        String refs = w.referencedWorks() == null ? null : String.join(" ", w.referencedWorks());
        jdbc.sql("""
                        INSERT INTO openalex_work (openalex_id, doi, title, publication_year, cited_by_count, referenced_works, fetched_at)
                        VALUES (:id, :doi, :title, :year, :cited, :refs, now())
                        ON CONFLICT (openalex_id) DO UPDATE SET doi = :doi, title = :title, publication_year = :year,
                          cited_by_count = :cited, fetched_at = now(),
                          referenced_works = COALESCE(:refs, openalex_work.referenced_works)
                        """)
                .param("id", w.id())
                .param("doi", w.doi())
                .param("title", w.title())
                .param("year", w.year())
                .param("cited", w.citedBy())
                .param("refs", refs)
                .update();
    }
}
