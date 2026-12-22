package dev.discovery.ranking;

import static org.assertj.core.api.Assertions.assertThat;

import dev.discovery.catalog.Title;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CatalogIndexTest {
    private final List<Title> snapshot = List.of(
            new Title("Q1", "Lunar Outpost", 2000, "An expedition", List.of("science fiction film")),
            new Title("Q2", "Lunar Outpost Returns", 2010, "A sequel", List.of("science fiction film")),
            new Title("Q3", "Night Shift", 2012, "A horror film", List.of("horror film")),
            new Title("Q4", "Lunar Rescue", 2001, "A moon mission", List.of("science fiction film")),
            new Title("Q5", "Dîner", 2004, "", List.of("comedy film"))
    );

    @Test
    void favorsExactTitlesAndNormalizesAccents() throws IOException {
        try (var index = new CatalogIndex(snapshot)) {
            assertThat(index.search(index.tokenize("LUNAR OUTPOST"))).startsWith("Q1", "Q2");
            assertThat(index.search(index.tokenize("diner"))).containsExactly("Q5");
        }
    }

    @Test
    void expandsGenreFeaturesWhenLexicalTermsAreAbsent() throws IOException {
        try (var index = new CatalogIndex(snapshot)) {
            assertThat(index.search(index.tokenize("spaceships"))).containsExactlyInAnyOrder("Q1", "Q2", "Q4");
            assertThat(index.search(index.tokenize("qzxv"))).isEmpty();
        }
    }

    @Test
    void recommendsGenreMatchesInEraOrderAndExcludesWatchedTitles() throws IOException {
        try (var index = new CatalogIndex(snapshot)) {
            assertThat(index.recommend("Q1", Set.of("Q1"))).containsExactly("Q4", "Q2");
            assertThat(index.recommend("Q1", Set.of("Q1", "Q4"))).containsExactly("Q2");
        }
    }
}
