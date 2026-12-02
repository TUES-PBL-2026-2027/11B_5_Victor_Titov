package tracker.collector.stop;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class StopRepository {

    private final JdbcTemplate jdbc;

    public StopRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Adds new stops and renames changed ones. Stops are never deleted: arrivals refer to their codes. */
    public void upsert(Map<Short, String> namesByCode) {
        jdbc.batchUpdate("""
                        INSERT INTO stop (code, name) VALUES (?, ?)
                        ON CONFLICT (code) DO UPDATE SET name = EXCLUDED.name
                        WHERE stop.name IS DISTINCT FROM EXCLUDED.name""",
                new ArrayList<>(namesByCode.entrySet()), 500, (ps, e) -> {
                    ps.setShort(1, e.getKey());
                    ps.setString(2, e.getValue());
                });
    }

    public List<Stop> findAll() {
        return jdbc.query("SELECT code, name FROM stop ORDER BY code",
                (rs, n) -> new Stop(rs.getShort("code"), rs.getString("name")));
    }

    public boolean exists(short code) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM stop WHERE code = ?)", Boolean.class, code));
    }
}
