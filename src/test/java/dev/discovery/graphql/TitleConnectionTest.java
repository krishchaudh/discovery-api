package dev.discovery.graphql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class TitleConnectionTest {
    private final List<String> ids = List.of("Q1", "Q2", "Q3");

    @Test
    void advancesThroughLastPageAndReturnsEmptyPageAfterLastEdge() {
        var first = TitleConnection.page("search:film", ids, 2, null);
        assertThat(first.edges()).extracting(TitleConnection.Edge::titleId).containsExactly("Q1", "Q2");
        assertThat(first.pageInfo().hasNextPage()).isTrue();
        assertThat(first.pageInfo().hasPreviousPage()).isFalse();
        var second = TitleConnection.page("search:film", ids, 2, first.pageInfo().endCursor());
        assertThat(second.edges()).extracting(TitleConnection.Edge::titleId).containsExactly("Q3");
        assertThat(second.pageInfo().hasNextPage()).isFalse();
        assertThat(second.pageInfo().hasPreviousPage()).isTrue();
        var last = TitleConnection.page("search:film", ids, 2, second.pageInfo().endCursor());
        assertThat(last.edges()).isEmpty();
        assertThat(last.pageInfo()).isEqualTo(new TitleConnection.PageInfo(false, true, null, null));
    }

    @Test
    void rejectsMalformedCursorsAndCursorsFromAnotherResultSet() {
        String cursor = TitleConnection.page("search:film", ids, 1, null).pageInfo().endCursor();
        assertThatThrownBy(() -> TitleConnection.page("search:film", ids, 1, "garbage"))
                .isInstanceOf(InvalidInput.class);
        assertThatThrownBy(() -> TitleConnection.page("search:another", ids, 1, cursor))
                .isInstanceOf(InvalidInput.class);
        assertThatThrownBy(() -> TitleConnection.page("search:film", ids.reversed(), 1, cursor))
                .isInstanceOf(InvalidInput.class);
    }
}
