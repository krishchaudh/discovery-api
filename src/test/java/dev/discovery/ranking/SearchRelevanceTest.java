package dev.discovery.ranking;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.discovery.catalog.CatalogRepository;
import dev.discovery.catalog.Title;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class SearchRelevanceTest {
    private static final List<Integer> CUTOFFS = List.of(5, 10);

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @Test
    void reportsRelevanceOnTheSeededCatalog() throws IOException {
        var dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).load().migrate();
        var catalog = new CatalogRepository(JdbcClient.create(dataSource)).indexSnapshot();
        var queries = judgedQueries();
        assertThat(queries).isNotEmpty().extracting(JudgedQuery::query).doesNotHaveDuplicates();
        assertThat(queries).extracting(JudgedQuery::category)
                .contains("title", "disambiguation", "franchise", "discovery");
        var catalogIds = catalog.stream().map(Title::id).collect(Collectors.toSet());

        var scores = new LinkedHashMap<String, List<List<SearchMetrics>>>();
        try (var index = new CatalogIndex(catalog)) {
            System.out.printf(Locale.ROOT, "%nEvaluated %d queries against %d titles%n", queries.size(), catalog.size());
            for (var query : queries) {
                assertThat(query.intent()).isNotBlank();
                assertThat(query.grades()).as("judgments for %s", query.query()).isNotEmpty();
                assertThat(query.grades().keySet()).isSubsetOf(catalogIds);
                assertThat(query.grades().values()).allMatch(grade -> grade != null && (grade == 1 || grade == 2));
                var tokens = index.tokenize(query.query());
                assertThat(tokens).isNotEmpty();

                for (var stage : rankings(index, tokens).entrySet()) {
                    var metrics = CUTOFFS.stream()
                            .map(k -> SearchMetrics.at(stage.getValue(), query.grades(), k))
                            .toList();
                    scores.computeIfAbsent(stage.getKey(), ignored -> new ArrayList<>()).add(metrics);
                    System.out.printf(Locale.ROOT, "%s [%s] | %s | %s%n", query.query(), query.category(),
                            stage.getKey(), columns(metrics));
                }
            }
        }

        System.out.println("\n| Ranker | Recall@5 | nDCG@5 | Recall@10 | nDCG@10 |");
        System.out.println("| --- | ---: | ---: | ---: | ---: |");
        scores.forEach((name, perQuery) -> {
            var averages = new ArrayList<SearchMetrics>();
            for (int i = 0; i < CUTOFFS.size(); i++) {
                final int cutoffIndex = i;
                var atCutoff = perQuery.stream().map(queryScores -> queryScores.get(cutoffIndex)).toList();
                double recall = atCutoff.stream().mapToDouble(SearchMetrics::recall).average().orElseThrow();
                double ndcg = atCutoff.stream().mapToDouble(SearchMetrics::ndcg).average().orElseThrow();
                averages.add(new SearchMetrics(recall, ndcg));
            }
            System.out.printf("| %s | %s |%n", name, columns(averages));
        });
    }

    private static Map<String, List<String>> rankings(CatalogIndex index, List<String> tokens) {
        var lexical = index.lexicalCandidates(tokens);
        var features = index.featureCandidates(tokens);
        var fused = CatalogIndex.fusedScores(lexical, features).entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey)
                .toList();

        var stages = new LinkedHashMap<String, List<String>>();
        stages.put("BM25", lexical);
        stages.put("Feature cosine", features);
        stages.put("Rank fusion", fused);
        stages.put("Fusion + rerank", index.search(tokens));
        return stages;
    }

    private static String columns(List<SearchMetrics> metrics) {
        var fields = new ArrayList<String>();
        for (var score : metrics) {
            fields.add(String.format(Locale.ROOT, "%.3f", score.recall()));
            fields.add(String.format(Locale.ROOT, "%.3f", score.ndcg()));
        }
        return String.join(" | ", fields);
    }

    private static List<JudgedQuery> judgedQueries() throws IOException {
        try (var resource = Objects.requireNonNull(SearchRelevanceTest.class.getResourceAsStream("judged-queries.json"),
                "judged-queries.json missing from the test classpath")) {
            return new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .readValue(resource, new TypeReference<>() {});
        }
    }

    private record JudgedQuery(String query, String category, String intent, Map<String, Integer> grades) {}
}
