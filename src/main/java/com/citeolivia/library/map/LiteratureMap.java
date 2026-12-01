package com.citeolivia.library.map;

import java.util.List;

/**
 * The literature map of a project, ready for the SVG template.
 *
 * @param total references in the project
 * @param withoutDoi references without DOI (cannot be placed)
 * @param notFound references whose DOI OpenAlex does not know
 * @param withoutYear found, but without publication year
 * @param error user-facing message if OpenAlex could not be reached, otherwise null
 */
public record LiteratureMap(
        List<Node> nodes,
        List<MapLayout.Line> lines,
        List<MapLayout.Tick> xTicks,
        List<MapLayout.Tick> yTicks,
        List<Suggestion> suggestions,
        int total,
        int withoutDoi,
        int notFound,
        int withoutYear,
        String error) {

    public int width() {
        return MapLayout.WIDTH;
    }

    public int height() {
        return MapLayout.HEIGHT;
    }

    public int plotLeft() {
        return MapLayout.LEFT;
    }

    public int plotBottom() {
        return MapLayout.HEIGHT - MapLayout.BOTTOM;
    }

    public int plotRight() {
        return MapLayout.WIDTH - MapLayout.RIGHT;
    }

    public int plotTop() {
        return MapLayout.TOP;
    }

    public long projectNodes() {
        return nodes.stream().filter(n -> !n.suggestion()).count();
    }

    /**
     * A point on the map.
     *
     * @param referenceId project reference (null for suggestions)
     * @param number suggestion number (0 for project references)
     */
    public record Node(
            Long referenceId,
            int number,
            String label,
            String tooltip,
            String x,
            String y,
            boolean suggestion,
            boolean labelLeft,
            boolean showLabel) {}

    /** A work outside the project that is cited by project references. */
    public record Suggestion(
            int number, String doi, String title, Integer year, int citedBy, int citedByProjectTitles) {}
}
