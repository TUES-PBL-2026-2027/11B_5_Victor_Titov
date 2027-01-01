package tracker.collector.serviceday;

import java.time.LocalDate;
import java.time.MonthDay;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ServiceDayRepository {

    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("MM-dd");

    private final JdbcTemplate jdbc;

    public ServiceDayRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Stores each day's timetable type. Days from {@code today} on are updated when the timetable
     * changes; earlier days only get added, so the record of what ran stays as it was.
     * Then marks the summer timetable days, {@code summerFrom} to {@code summerTo} in every year.
     */
    public void save(Map<LocalDate, DayType> dayTypes, LocalDate today, MonthDay summerFrom, MonthDay summerTo) {
        jdbc.batchUpdate("""
                        INSERT INTO service_day (day, day_type) VALUES (?, ?)
                        ON CONFLICT (day) DO UPDATE SET day_type = EXCLUDED.day_type
                        WHERE service_day.day >= ? AND service_day.day_type <> EXCLUDED.day_type""",
                new ArrayList<>(dayTypes.entrySet()), 500, (ps, e) -> {
                    ps.setObject(1, e.getKey());
                    ps.setShort(2, e.getValue().code());
                    ps.setObject(3, today);
                });
        String from = summerFrom.format(MONTH_DAY), to = summerTo.format(MONTH_DAY);
        jdbc.update("""
                        UPDATE service_day SET summer = to_char(day, 'MM-DD') BETWEEN ? AND ?
                        WHERE summer IS DISTINCT FROM (to_char(day, 'MM-DD') BETWEEN ? AND ?)""",
                from, to, from, to);
    }

    public record ServiceDay(LocalDate day, DayType dayType, boolean summer) {
    }

    public List<ServiceDay> findAll() {
        return jdbc.query("SELECT day, day_type, summer FROM service_day ORDER BY day",
                (rs, n) -> new ServiceDay(rs.getObject("day", LocalDate.class),
                        DayType.fromCode(rs.getShort("day_type")), rs.getBoolean("summer")));
    }
}
