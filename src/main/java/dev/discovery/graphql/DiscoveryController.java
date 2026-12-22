package dev.discovery.graphql;

import dev.discovery.catalog.CatalogRepository;
import dev.discovery.catalog.Title;
import dev.discovery.graphql.DiscoveryService.DiscoveryRow;
import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import graphql.schema.DataFetchingEnvironment;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.BatchMapping;
import org.springframework.graphql.data.method.annotation.GraphQlExceptionHandler;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.data.method.annotation.SchemaMapping;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.stereotype.Controller;

@Controller
public class DiscoveryController {
    private final DiscoveryService discovery;
    private final CatalogRepository catalog;
    private final Timer batchTime;
    private final DistributionSummary batchSize;

    DiscoveryController(DiscoveryService discovery, CatalogRepository catalog, MeterRegistry meters) {
        this.discovery = discovery;
        this.catalog = catalog;
        batchTime = meters.timer("discovery.catalog.batch");
        batchSize = meters.summary("discovery.catalog.batch.size");
    }

    @QueryMapping
    public TitleConnection search(@Argument String query, @Argument int first, @Argument String after) {
        return discovery.search(query, first, after);
    }

    @QueryMapping
    public List<DiscoveryRow> personalizedRows(@Argument String viewerId) {
        return discovery.personalizedRows(viewerId);
    }

    @QueryMapping
    public DiscoveryRow personalizedRow(@Argument String viewerId, @Argument String rowId) {
        return discovery.personalizedRow(viewerId, rowId);
    }

    @SchemaMapping(typeName = "DiscoveryRow")
    public TitleConnection titles(DiscoveryRow row, @Argument int first, @Argument String after) {
        return row.titles(first, after);
    }

    @BatchMapping(typeName = "TitleEdge", field = "node", maxBatchSize = 200)
    public Map<TitleConnection.Edge, Title> nodes(List<TitleConnection.Edge> edges) {
        Set<String> ids = edges.stream().map(TitleConnection.Edge::titleId).collect(Collectors.toSet());
        batchSize.record(ids.size());
        Map<String, Title> titles = batchTime.record(() -> catalog.titlesById(ids));
        return edges.stream().filter(edge -> titles.containsKey(edge.titleId()))
                .collect(Collectors.toMap(edge -> edge, edge -> titles.get(edge.titleId())));
    }

    @GraphQlExceptionHandler
    public GraphQLError invalidInput(InvalidInput exception, DataFetchingEnvironment environment) {
        return GraphqlErrorBuilder.newError(environment).errorType(ErrorType.BAD_REQUEST)
                .message(exception.getMessage()).build();
    }

    @GraphQlExceptionHandler
    public GraphQLError resourceNotFound(ResourceNotFound exception, DataFetchingEnvironment environment) {
        return GraphqlErrorBuilder.newError(environment).errorType(ErrorType.NOT_FOUND)
                .message(exception.getMessage()).build();
    }
}
