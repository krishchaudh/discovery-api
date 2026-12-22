package dev.discovery.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.graphql.tester.AutoConfigureGraphQlTester;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.graphql.test.tester.GraphQlTester;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureGraphQlTester
@Testcontainers
class DiscoveryGraphQlTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    private static final String SEARCH = """
            query Find($query: String!, $first: Int! = 10, $after: String) {
              search(query: $query, first: $first, after: $after) {
                edges { cursor node { id name releaseYear genres } }
                pageInfo { hasNextPage hasPreviousPage startCursor endCursor }
              }
            }
            """;
    private static final String ROWS = """
            query Rows($viewer: ID!) {
              personalizedRows(viewerId: $viewer) {
                id label
                titles(first: 3) {
                  edges { node { id name } }
                  pageInfo { hasNextPage }
                }
              }
            }
            """;

    @Autowired
    GraphQlTester graphQl;

    @Autowired
    MeterRegistry meters;

    @Test
    void searchesTheSeededCatalogAndBatchesTitleHydrationIntoOneQuery() {
        long batchesBefore = meters.get("discovery.catalog.batch").timer().count();
        search("the matrix").variable("first", 8).execute()
                .path("search.edges[*].node.id").entityList(String.class).hasSize(8)
                .path("search.edges[0].node.id").entity(String.class).isEqualTo("Q83495")
                .path("search.edges[0].node.releaseYear").entity(Integer.class).isEqualTo(1999);
        assertThat(meters.get("discovery.catalog.batch").timer().count() - batchesBefore).isEqualTo(1);
    }

    @Test
    void continuesTheSameRankingAcrossPagesAndRejectsACursorFromADifferentQuery() {
        var pageOne = search("science fiction").variable("first", 3).execute();
        var firstIds = pageOne.path("search.edges[*].node.id").entityList(String.class).get();
        String cursor = pageOne.path("search.pageInfo.endCursor").entity(String.class).get();
        pageOne.path("search.pageInfo.hasNextPage").entity(Boolean.class).isEqualTo(true);

        var pageTwo = search("Science Fiction").variable("first", 3).variable("after", cursor).execute();
        var secondIds = pageTwo.path("search.edges[*].node.id").entityList(String.class).get();
        assertThat(secondIds).hasSize(3).doesNotContainAnyElementsOf(firstIds);
        pageTwo.path("search.pageInfo.hasPreviousPage").entity(Boolean.class).isEqualTo(true);
        search("comedy").variable("after", cursor).execute().errors()
                .expect(error -> error.getErrorType() == ErrorType.BAD_REQUEST).verify();
    }

    @Test
    void returnsEmptyResultsForAnUnmatchedSearch() {
        search("xqzvnotatitle").execute()
                .path("search.edges").entityList(Object.class).hasSize(0)
                .path("search.pageInfo.endCursor").valueIsNull()
                .path("search.pageInfo.hasNextPage").entity(Boolean.class).isEqualTo(false);
    }

    @Test
    void validatesQueryAndPageSize() {
        search("?!").execute().errors()
                .expect(error -> error.getErrorType() == ErrorType.BAD_REQUEST).verify();
        search("film").variable("first", 51).execute().errors()
                .expect(error -> error.getErrorType() == ErrorType.BAD_REQUEST).verify();
    }

    @Test
    void buildsIndependentRowsFromRecentHistoryAndExcludesWatchedTitles() {
        graphQl.document(ROWS).variable("viewer", "demo-scifi").execute()
                .path("personalizedRows[*].id").entityList(String.class).containsExactly("Q83495", "Q184843")
                .path("personalizedRows[0].label").entity(String.class).isEqualTo("Because you watched The Matrix")
                .path("personalizedRows[0].titles.edges[*].node.id").entityList(String.class)
                .hasSize(3).doesNotContain("Q83495", "Q184843", "Q103569");
    }

    @Test
    void paginatesOnePersonalizedRowAndRejectsACursorFromAnotherRow() {
        String rowPage = """
                query Row($row: ID!, $after: String) {
                  personalizedRow(viewerId: "demo-scifi", rowId: $row) {
                    titles(first: 1, after: $after) {
                      edges { node { id } }
                      pageInfo { endCursor hasPreviousPage }
                    }
                  }
                }
                """;
        var initial = graphQl.document(rowPage).variable("row", "Q83495").execute();
        String initialId = initial.path("personalizedRow.titles.edges[0].node.id").entity(String.class).get();
        String cursor = initial.path("personalizedRow.titles.pageInfo.endCursor").entity(String.class).get();

        graphQl.document(rowPage).variable("row", "Q83495").variable("after", cursor).execute()
                .path("personalizedRow.titles.edges[*].node.id").entityList(String.class)
                .hasSize(1).doesNotContain(initialId)
                .path("personalizedRow.titles.pageInfo.hasPreviousPage").entity(Boolean.class).isEqualTo(true);
        graphQl.document(rowPage).variable("row", "Q184843").variable("after", cursor).execute().errors()
                .expect(error -> error.getErrorType() == ErrorType.BAD_REQUEST).verify();
    }

    @Test
    void distinguishesAnEmptyHistoryFromAnUnknownViewer() {
        graphQl.document(ROWS).variable("viewer", "demo-empty").execute()
                .path("personalizedRows").entityList(Object.class).hasSize(0);
        graphQl.document(ROWS).variable("viewer", "missing").execute().errors()
                .expect(error -> error.getErrorType() == ErrorType.NOT_FOUND).verify();
    }

    @Test
    void rejectsExcessiveGraphQlComplexityBeforeResolvingTitles() {
        long batchesBefore = meters.get("discovery.catalog.batch").timer().count();
        String field = ": search(query: \"film\", first: 50) { edges { node { id name description genres } } }";
        graphQl.document("{ a" + field + " b" + field + " c" + field + " d" + field + " }")
                .execute().errors().expect(error -> error.getMessage().contains("maximum query complexity")).verify();
        assertThat(meters.get("discovery.catalog.batch").timer().count()).isEqualTo(batchesBefore);
    }

    private GraphQlTester.Request<?> search(String query) {
        return graphQl.document(SEARCH).variable("query", query);
    }
}
