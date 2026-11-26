package tracker.collector.line;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class LineRepository {

    private record Key(TransportType type, String name) {
    }

    private final JdbcClient jdbc;
    /** Lines almost never change, so ids are cached after the first lookup. */
    private final Map<Key, Short> idCache = new ConcurrentHashMap<>();

    public LineRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Line> findAll() {
        return jdbc.sql("SELECT id, transport_type, name FROM line ORDER BY transport_type, name")
                .query((rs, n) -> new Line(rs.getShort("id"),
                        TransportType.fromCode(rs.getShort("transport_type")), rs.getString("name")))
                .list();
    }

    /** Returns the line's id, creating the line the first time it is seen. */
    public short idFor(TransportType type, String name) {
        return idCache.computeIfAbsent(new Key(type, name), k -> findId(k)
                // Only insert when missing: a failed insert still uses up an identity value,
                // and smallint ids are limited to 32767.
                .or(() -> insert(k))
                .or(() -> findId(k)) // another process inserted it at the same time
                .orElseThrow());
    }

    private Optional<Short> findId(Key k) {
        return jdbc.sql("SELECT id FROM line WHERE transport_type = ? AND name = ?")
                .params(k.type().code(), k.name())
                .query(Short.class)
                .optional();
    }

    private Optional<Short> insert(Key k) {
        return jdbc.sql("""
                        INSERT INTO line (transport_type, name) VALUES (?, ?)
                        ON CONFLICT (transport_type, name) DO NOTHING
                        RETURNING id""")
                .params(k.type().code(), k.name())
                .query(Short.class)
                .optional();
    }
}
