package dev.discovery.ranking;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

record SearchMetrics(double recall, double ndcg) {
    static SearchMetrics at(List<String> rankedIds, Map<String, Integer> grades, int k) {
        if (k < 1) {
            throw new IllegalArgumentException("k must be positive");
        }

        var idealGrades = grades.values().stream()
                .filter(grade -> grade > 0)
                .sorted(Comparator.reverseOrder())
                .toList();
        if (idealGrades.isEmpty()) {
            return new SearchMetrics(0, 0);
        }

        double idealDcg = 0;
        for (int i = 0; i < Math.min(k, idealGrades.size()); i++) {
            idealDcg += discountedGain(idealGrades.get(i), i);
        }

        var seen = new HashSet<String>();
        int hits = 0;
        double dcg = 0;
        for (int i = 0; i < Math.min(k, rankedIds.size()); i++) {
            String id = rankedIds.get(i);
            int grade = grades.getOrDefault(id, 0);
            if (grade > 0 && seen.add(id)) {
                hits++;
                dcg += discountedGain(grade, i);
            }
        }
        return new SearchMetrics((double) hits / idealGrades.size(), dcg / idealDcg);
    }

    private static double discountedGain(int grade, int position) {
        return (Math.pow(2, grade) - 1) / (Math.log(position + 2) / Math.log(2));
    }
}
