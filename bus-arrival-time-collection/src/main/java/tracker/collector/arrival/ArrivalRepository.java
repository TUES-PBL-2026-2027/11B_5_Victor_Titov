package tracker.collector.arrival;

import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ArrivalRepository {

    private final JdbcTemplate jdbc;

    public ArrivalRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Inserts in one batch; arrivals that are already stored are skipped. */
    public void saveAll(List<Arrival> arrivals) {
        jdbc.batchUpdate("""
                        INSERT INTO arrival (line_id, stop_code, arrived_at) VALUES (?, ?, ?)
                        ON CONFLICT DO NOTHING""",
                arrivals, 500, (ps, a) -> {
                    ps.setShort(1, a.lineId());
                    ps.setShort(2, a.stopCode());
                    ps.setObject(3, a.arrivedAt());
                });
    }

    /** A line's arrivals in [from, to), oldest first. */
    public List<Arrival> findByLine(short lineId, OffsetDateTime from, OffsetDateTime to) {
        return jdbc.query("""
                        SELECT line_id, stop_code, arrived_at FROM arrival
                        WHERE line_id = ? AND arrived_at >= ? AND arrived_at < ?
                        ORDER BY arrived_at""",
                (rs, n) -> new Arrival(rs.getShort("line_id"), rs.getShort("stop_code"),
                        rs.getObject("arrived_at", OffsetDateTime.class)),
                lineId, from, to);
    }
}
