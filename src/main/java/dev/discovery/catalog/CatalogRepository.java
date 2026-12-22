package dev.discovery.catalog;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class CatalogRepository {
    private static final String TITLE_COLUMNS = "id, name, release_year, description, genres";
    private static final RowMapper<Title> TITLE = (rs, row) -> new Title(
            rs.getString("id"),
            rs.getString("name"),
            rs.getObject("release_year", Integer.class),
            rs.getString("description"),
            List.of((String[]) rs.getArray("genres").getArray())
    );

    private final JdbcClient jdbc;

    public CatalogRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Title> indexSnapshot() {
        return jdbc.sql("SELECT " + TITLE_COLUMNS + " FROM title ORDER BY id")
                .query(TITLE).list();
    }

    public Map<String, Title> titlesById(Collection<String> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("SELECT " + TITLE_COLUMNS + " FROM title WHERE id IN (:ids)")
                .param("ids", ids)
                .query(TITLE).list().stream()
                .collect(Collectors.toMap(Title::id, Function.identity()));
    }

    public boolean viewerExists(String viewerId) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM viewer WHERE id = :viewer)")
                .param("viewer", viewerId)
                .query(Boolean.class).single();
    }

    public List<String> watchedTitles(String viewerId) {
        return jdbc.sql("""
                SELECT title_id FROM watch_history
                WHERE viewer_id = :viewer
                ORDER BY watched_at DESC, title_id
                """)
                .param("viewer", viewerId)
                .query(String.class).list();
    }
}
