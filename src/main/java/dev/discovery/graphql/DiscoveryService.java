package dev.discovery.graphql;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.discovery.catalog.CatalogRepository;
import dev.discovery.ranking.CatalogIndex;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class DiscoveryService {
    private static final Pattern VIEWER_ID = Pattern.compile("[a-z0-9-]{1,40}");
    private static final int MAX_QUERY_CHARS = 128;
    private static final int MAX_QUERY_TOKENS = 12;
    static final int MAX_ROWS = 2;

    private final CatalogIndex index;
    private final CatalogRepository catalog;
    private final Timer rankTime;
    private final Cache<List<String>, List<String>> searches;
    private final Cache<String, List<DiscoveryRow>> rows;

    DiscoveryService(CatalogIndex index, CatalogRepository catalog, MeterRegistry meters) {
        this.index = index;
        this.catalog = catalog;
        rankTime = meters.timer("discovery.search.rank");
        searches = CaffeineCacheMetrics.monitor(meters, Caffeine.newBuilder()
                .maximumSize(1_000).expireAfterWrite(Duration.ofMinutes(5)).recordStats().build(), "search");
        rows = CaffeineCacheMetrics.monitor(meters, Caffeine.newBuilder()
                .maximumSize(1_000).expireAfterWrite(Duration.ofMinutes(1)).recordStats().build(), "personalized");
    }

    TitleConnection search(String query, int first, String after) {
        TitleConnection.validatePageSize(first);
        if (query.isBlank() || query.length() > MAX_QUERY_CHARS) {
            throw new InvalidInput("query must contain between 1 and 128 characters");
        }
        List<String> tokens = index.tokenize(query);
        if (tokens.isEmpty() || tokens.size() > MAX_QUERY_TOKENS) {
            throw new InvalidInput("query must contain between 1 and 12 searchable terms");
        }
        List<String> ids = searches.get(tokens, key -> rankTime.record(() -> index.search(key)));
        return TitleConnection.page("search:" + String.join(" ", tokens), ids, first, after);
    }

    List<DiscoveryRow> personalizedRows(String viewerId) {
        if (!VIEWER_ID.matcher(viewerId).matches()) {
            throw new InvalidInput("viewerId must contain 1 to 40 lowercase letters, digits, or hyphens");
        }
        return rows.get(viewerId, this::rankRows);
    }

    DiscoveryRow personalizedRow(String viewerId, String rowId) {
        return personalizedRows(viewerId).stream()
                .filter(row -> row.id().equals(rowId))
                .findFirst().orElseThrow(() -> new ResourceNotFound("Discovery row does not exist"));
    }

    private List<DiscoveryRow> rankRows(String viewerId) {
        if (!catalog.viewerExists(viewerId)) {
            throw new ResourceNotFound("Viewer does not exist");
        }
        List<String> history = catalog.watchedTitles(viewerId);
        Set<String> watched = Set.copyOf(history);
        return history.stream().limit(MAX_ROWS)
                .map(anchor -> new DiscoveryRow(anchor, "Because you watched " + index.titleName(anchor),
                        "viewer:" + viewerId + ":" + anchor, index.recommend(anchor, watched)))
                .toList();
    }

    record DiscoveryRow(String id, String label, String scope, List<String> rankedIds) {
        TitleConnection titles(int first, String after) {
            TitleConnection.validatePageSize(first);
            return TitleConnection.page(scope, rankedIds, first, after);
        }
    }
}
