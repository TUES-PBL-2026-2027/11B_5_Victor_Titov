package tracker.collector.line;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class LineRepository {

    /** What a line should look like according to the timetable. */
    public record LineDefinition(String routeId, TransportType transportType, String name) {
    }

    private final JdbcClient jdbc;

    public LineRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Line> findAll() {
        return jdbc.sql("SELECT id, gtfs_route_id, transport_type, name FROM line ORDER BY transport_type, name, gtfs_route_id")
                .query((rs, n) -> new Line(rs.getShort("id"), rs.getString("gtfs_route_id"),
                        TransportType.fromCode(rs.getShort("transport_type")), rs.getString("name")))
                .list();
    }

    public boolean exists(short id) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM line WHERE id = ?)").params(id).query(Boolean.class).single();
    }

    /**
     * Makes the line table match the timetable and returns line ids by route id.
     * Lines that disappeared from the timetable are kept, because stored arrivals refer to them.
     */
    public Map<String, Short> sync(Collection<LineDefinition> definitions) {
        Map<String, Line> existing = findAll().stream()
                .collect(Collectors.toMap(Line::routeId, Function.identity()));
        Map<String, Short> ids = HashMap.newHashMap(definitions.size());
        for (LineDefinition d : definitions) {
            Line line = existing.get(d.routeId());
            if (line == null) {
                ids.put(d.routeId(), insert(d));
                continue;
            }
            if (line.transportType() != d.transportType() || !line.name().equals(d.name())) {
                jdbc.sql("UPDATE line SET transport_type = ?, name = ? WHERE id = ?")
                        .params(d.transportType().code(), d.name(), line.id())
                        .update();
            }
            ids.put(d.routeId(), line.id());
        }
        return Map.copyOf(ids);
    }

    private short insert(LineDefinition d) {
        // Only reached for routes not in the table yet: every insert attempt, even one that
        // hits ON CONFLICT, uses up an identity value, and smallint ids stop at 32767.
        return jdbc.sql("""
                        INSERT INTO line (gtfs_route_id, transport_type, name) VALUES (?, ?, ?)
                        ON CONFLICT (gtfs_route_id) DO NOTHING
                        RETURNING id""")
                .params(d.routeId(), d.transportType().code(), d.name())
                .query(Short.class)
                .optional()
                .orElseGet(() -> jdbc.sql("SELECT id FROM line WHERE gtfs_route_id = ?") // inserted concurrently
                        .params(d.routeId()).query(Short.class).single());
    }
}
