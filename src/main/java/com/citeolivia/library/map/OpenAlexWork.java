package com.citeolivia.library.map;

import java.util.List;

/**
 * A work in OpenAlex.
 *
 * @param id OpenAlex id, e.g. "W2919115771"
 * @param doi lower case DOI without resolver prefix, or null
 * @param referencedWorks OpenAlex ids of the works it cites; null if not loaded
 */
public record OpenAlexWork(
        String id, String doi, String title, Integer year, int citedBy, List<String> referencedWorks) {}
