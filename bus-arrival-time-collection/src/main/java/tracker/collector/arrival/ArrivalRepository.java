package tracker.collector.arrival;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import tracker.collector.serviceday.DayType;

@Repository
public class ArrivalRepository {

    private final JdbcTemplate jdbc;

    public ArrivalRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Inserts in batches; arrivals that are already stored are skipped. */
    public void saveAll(List<Arrival> arrivals) {
        if (arrivals.isEmpty()) return;
        jdbc.batchUpdate("""
                        INSERT INTO arrival (line_id, stop_code, delay_s, vehicle_no, arrived_at) VALUES (?, ?, ?, ?, ?)
                        ON CONFLICT DO NOTHING""",
                arrivals, 500, (ps, a) -> {
                    ps.setShort(1, a.lineId());
                    ps.setShort(2, a.stopCode());
                    ps.setObject(3, a.delaySeconds(), Types.SMALLINT);
                    ps.setObject(4, a.vehicleNo(), Types.SMALLINT);
                    ps.setObject(5, a.arrivedAt());
                });
    }

    /**
     * The service day an arrival belongs to: days start at 04:00 Sofia time, so arrivals after midnight
     * count for the day before, like the timetable's after-midnight trips.
     */
    static final String SERVICE_DAY_OF_ARRIVAL = "((a.arrived_at AT TIME ZONE 'Europe/Sofia') - interval '4 hours')::date";

    /**
     * One page of the arrivals matching the query, oldest first. Arrivals with the same time are never
     * split between pages (the collector stores a whole poll's arrivals with one time), so a page can
     * be a little shorter than the limit.
     */
    public ArrivalPage findPage(ArrivalQuery q) {
        List<RecordedArrival> rows = find(q, q.limit() + 1L);
        if (rows.size() <= q.limit()) return new ArrivalPage(rows, null);

        OffsetDateTime boundary = rows.get(q.limit()).arrivedAt();
        int end = q.limit();
        while (end > 0 && rows.get(end - 1).arrivedAt().isEqual(boundary)) end--;
        if (end > 0) return new ArrivalPage(List.copyOf(rows.subList(0, end)), boundary);

        // More arrivals share this one time than the limit allows (only with a tiny limit): return them all
        OffsetDateTime justAfter = boundary.plusNanos(1_000); // the database stores microseconds
        boolean last = q.to() != null && !justAfter.isBefore(q.to());
        ArrivalQuery group = new ArrivalQuery(q.lineId(), q.stopCode(), boundary, last ? q.to() : justAfter,
                q.dayType(), q.summer(), q.limit());
        return new ArrivalPage(find(group, null), last ? null : justAfter);
    }

    private List<RecordedArrival> find(ArrivalQuery q, Long limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT a.line_id, a.stop_code, a.delay_s, a.vehicle_no, a.arrived_at, d.day_type, d.summer
                FROM arrival a LEFT JOIN service_day d ON d.day = %s
                WHERE true""".formatted(SERVICE_DAY_OF_ARRIVAL));
        List<Object> params = new ArrayList<>();
        if (q.lineId() != null) {
            sql.append(" AND a.line_id = ?");
            params.add(q.lineId());
        }
        if (q.stopCode() != null) {
            sql.append(" AND a.stop_code = ?");
            params.add(q.stopCode());
        }
        if (q.from() != null) {
            sql.append(" AND a.arrived_at >= ?");
            params.add(q.from());
        }
        if (q.to() != null) {
            sql.append(" AND a.arrived_at < ?");
            params.add(q.to());
        }
        if (q.dayType() != null) {
            sql.append(" AND d.day_type = ?");
            params.add(q.dayType().code());
        }
        if (q.summer() != null) {
            sql.append(" AND d.summer = ?");
            params.add(q.summer());
        }
        sql.append(" ORDER BY a.arrived_at, a.line_id, a.stop_code, a.vehicle_no");
        if (limit != null) {
            sql.append(" LIMIT ?");
            params.add(limit);
        }
        return jdbc.query(sql.toString(), (rs, n) -> {
            short dayType = rs.getShort("day_type");
            boolean noDay = rs.wasNull();
            boolean summer = rs.getBoolean("summer");
            return new RecordedArrival(rs.getShort("line_id"), rs.getShort("stop_code"),
                    nullableShort(rs, "delay_s"), nullableShort(rs, "vehicle_no"),
                    rs.getObject("arrived_at", OffsetDateTime.class),
                    noDay ? null : DayType.fromCode(dayType), noDay ? null : summer);
        }, params.toArray());
    }

    private static Short nullableShort(ResultSet rs, String column) throws SQLException {
        short value = rs.getShort(column);
        return rs.wasNull() ? null : value;
    }
}
