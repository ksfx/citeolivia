package com.citeolivia.library.map;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class MapLayoutTests {

    @Test
    void placesYearsLeftToRightAndCitationsBottomToTop() {
        MapLayout.Result r = MapLayout.layout(
                List.of(
                        new MapLayout.Point("old", 1990, 100, false),
                        new MapLayout.Point("new", 2020, 10_000, false),
                        new MapLayout.Point("s", 2005, 1_000, true)),
                List.<String[]>of(new String[] {"new", "old"}, new String[] {"new", "s"}, new String[] {"x", "old"}));

        double oldX = Double.parseDouble(r.point("old").x());
        double newX = Double.parseDouble(r.point("new").x());
        double oldY = Double.parseDouble(r.point("old").y());
        double newY = Double.parseDouble(r.point("new").y());
        assertThat(newX).isGreaterThan(oldX);
        assertThat(newY).isLessThan(oldY); // more citations = higher on the map
        assertThat(r.lines()).hasSize(2); // edge to unknown key "x" is dropped
        assertThat(r.lines().get(1).toSuggestion()).isTrue();
        // y axis covers only the decades of the data (100 .. 10 Tsd.)
        assertThat(r.yTicks())
                .extracting(MapLayout.Tick::label)
                .containsExactly("100", "1 Tsd.", "10 Tsd.")
                .doesNotContain("1");
    }

    @Test
    void separatesIdenticalPointsAndKeepsLabelsInside() {
        MapLayout.Result r = MapLayout.layout(
                List.of(
                        new MapLayout.Point("a", 2020, 50, false),
                        new MapLayout.Point("b", 2020, 50, false),
                        new MapLayout.Point("c", 2000, 5, false)),
                List.of());
        assertThat(r.point("a").x() + r.point("a").y())
                .isNotEqualTo(r.point("b").x() + r.point("b").y());
        assertThat(r.point("a").labelLeft()).isTrue(); // newest year sits near the right edge
        assertThat(r.point("c").labelLeft()).isFalse();
    }

    @Test
    void parsesOpenAlexResponses() {
        String json = """
                {"results":[{"id":"https://openalex.org/W2919115771","doi":"https://doi.org/10.1038/NATURE14539",
                  "title":"Deep learning","publication_year":2015,"cited_by_count":112525,
                  "referenced_works":["https://openalex.org/W1","https://openalex.org/W2"]},
                 {"id":"https://openalex.org/W5","doi":null,"title":"Ohne DOI","publication_year":null,"cited_by_count":3}]}
                """;
        List<OpenAlexWork> works = OpenAlexJson.works(json);
        assertThat(works).hasSize(2);
        assertThat(works.get(0).id()).isEqualTo("W2919115771");
        assertThat(works.get(0).doi()).isEqualTo("10.1038/nature14539");
        assertThat(works.get(0).referencedWorks()).containsExactly("W1", "W2");
        assertThat(works.get(1).doi()).isNull();
        assertThat(works.get(1).year()).isNull();
        assertThat(works.get(1).referencedWorks()).isNull(); // not requested -> not loaded

        String preprint = """
                {"results":[{"id":"https://openalex.org/W1686810756","doi":"https://doi.org/10.48550/arxiv.1409.1556",
                  "title":"Very Deep Convolutional Networks","publication_year":2014,"type":"preprint",
                  "authorships":[{"author":{"display_name":"Karen Simonyan"}},{"author":{"display_name":"Andrew Zisserman"}}],
                  "primary_location":{"source":{"display_name":"arXiv (Cornell University)"}}}]}
                """;
        var draft = OpenAlexJson.draft(preprint).orElseThrow();
        assertThat(draft.getTitle()).isEqualTo("Very Deep Convolutional Networks");
        assertThat(draft.getYear()).isEqualTo("2014");
        assertThat(draft.getGenre()).isEqualTo("Preprint");
        assertThat(draft.getDoi()).isEqualTo("10.48550/arxiv.1409.1556");
        assertThat(draft.authors()).extracting(c -> c.lastName()).containsExactly("Simonyan", "Zisserman");
    }

    @Test
    void hidesLabelsThatWouldOverlap() {
        MapLayout.Result r = MapLayout.layout(
                List.of(
                        new MapLayout.Point("big", 2010, 5000, false, 12),
                        new MapLayout.Point("near", 2010, 4800, false, 12),
                        new MapLayout.Point("far", 1990, 10, false, 12)),
                List.of());
        assertThat(r.point("big").showLabel()).isTrue(); // most cited wins
        assertThat(r.point("near").showLabel()).isFalse();
        assertThat(r.point("far").showLabel()).isTrue();
    }
}
