package dev.discovery.ranking;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

record FeatureVector(Map<String, Double> weights, double length) {
    static FeatureVector of(Map<String, Double> weights) {
        double squaredLength = weights.values().stream().mapToDouble(value -> value * value).sum();
        return new FeatureVector(Collections.unmodifiableMap(new TreeMap<>(weights)), Math.sqrt(squaredLength));
    }

    static Map<String, Double> weights(List<String> tokens, double weight) {
        var weights = new HashMap<String, Double>();
        add(weights, tokens, weight);
        return weights;
    }

    static void add(Map<String, Double> weights, List<String> tokens, double weight) {
        tokens.forEach(token -> weights.merge(token, weight, Math::max));
    }

    double cosine(FeatureVector other) {
        if (length == 0 || other.length == 0) {
            return 0;
        }
        double dotProduct = 0;
        for (var entry : weights.entrySet()) {
            dotProduct += entry.getValue() * other.weights.getOrDefault(entry.getKey(), 0.0);
        }
        return dotProduct / (length * other.length);
    }
}
