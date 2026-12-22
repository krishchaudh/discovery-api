package dev.discovery.graphql;

import graphql.analysis.FieldComplexityEnvironment;
import graphql.analysis.MaxQueryComplexityInstrumentation;
import graphql.analysis.MaxQueryDepthInstrumentation;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GraphQlLimits {
    @Bean
    MaxQueryDepthInstrumentation depthLimit() {
        return new MaxQueryDepthInstrumentation(12);
    }

    @Bean
    MaxQueryComplexityInstrumentation complexityLimit() {
        return new MaxQueryComplexityInstrumentation(1_000, GraphQlLimits::fieldCost);
    }

    private static int fieldCost(FieldComplexityEnvironment field, int children) {
        return switch (field.getFieldDefinition().getName()) {
            case "search", "titles" -> {
                int first = (Integer) field.getArguments().getOrDefault("first", 10);
                // The resolver reports invalid page sizes. Clamp here to keep calculation bounded.
                yield 1 + Math.clamp(first, 1, TitleConnection.MAX_PAGE_SIZE) * children;
            }
            case "personalizedRows" -> 1 + DiscoveryService.MAX_ROWS * children;
            default -> 1 + children;
        };
    }
}
