package com.citeolivia.library;

import java.util.List;

/**
 * Knowledge item prepared for display.
 *
 * @param reference the source (null for own thoughts)
 * @param source short source, e.g. "Müller 2020"
 * @param citation in-text citation including the page, e.g. "(Müller, 2020, S. 12)"
 * @param categories assigned categories in outline order
 * @param authorName display name of the member who created the item
 * @param mine whether the current user created the item
 */
public record KnowledgeView(
        KnowledgeItem item,
        Reference reference,
        String source,
        String citation,
        List<CategoryNode> categories,
        String authorName,
        boolean mine) {}
