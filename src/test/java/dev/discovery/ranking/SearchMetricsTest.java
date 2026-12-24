package dev.discovery.ranking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SearchMetricsTest {
    private static final Map<String, Integer> GRADES = Map.of("strong", 2, "partial", 1, "irrelevant", 0);

    @Test
    void givesAnIdealRankingFullCredit() {
        assertThat(SearchMetrics.at(List.of("strong", "partial"), GRADES, 10))
                .isEqualTo(new SearchMetrics(1, 1));
    }

    @Test
    void usesAllRelevantJudgmentsForRecallAndTheCutoffForIdealGain() {
        var scores = SearchMetrics.at(List.of("partial", "strong"), GRADES, 1);

        assertThat(scores.recall()).isEqualTo(0.5);
        assertThat(scores.ndcg()).isCloseTo(1.0 / 3, within(1e-12));
    }

    @Test
    void discountsLowerRanksAndDoesNotCountUnjudgedOrDuplicateIds() {
        var scores = SearchMetrics.at(List.of("unjudged", "partial", "partial", "strong"), GRADES, 4);
        double secondRankDiscount = Math.log(2) / Math.log(3);
        double expectedNdcg = (secondRankDiscount + 3 * Math.log(2) / Math.log(5))
                / (3 + secondRankDiscount);

        assertThat(scores.recall()).isEqualTo(1);
        assertThat(scores.ndcg()).isCloseTo(expectedNdcg, within(1e-12));
        assertThat(SearchMetrics.at(List.of("unjudged", "partial", "partial", "strong"), GRADES, 3).recall())
                .isEqualTo(0.5);
    }

    @Test
    void givesEmptyResultsOrZeroRelevantJudgmentsNoCredit() {
        var zero = new SearchMetrics(0, 0);
        assertThat(SearchMetrics.at(List.of(), GRADES, 5)).isEqualTo(zero);
        assertThat(SearchMetrics.at(List.of("irrelevant"), GRADES, 5)).isEqualTo(zero);
        assertThat(SearchMetrics.at(List.of("strong"), Map.of(), 5)).isEqualTo(zero);
    }

    @Test
    void rejectsNonPositiveCutoffs() {
        assertThatIllegalArgumentException().isThrownBy(() -> SearchMetrics.at(List.of(), GRADES, 0));
    }
}
