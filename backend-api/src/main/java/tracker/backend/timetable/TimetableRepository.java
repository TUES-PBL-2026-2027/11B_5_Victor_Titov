package tracker.backend.timetable;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads the timetable from the database. */
@Repository
public class TimetableRepository {

    private final JdbcClient jdbc;

    public TimetableRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A platform on a line's route. */
    public record Platform(String stopId, Stop stop) {
    }

    /** @param shapeId its path on the map, or null */
    public record TripRoute(String tripId, String routeId, int direction, String headsign, String shapeId, List<String> stopIds) {
    }

    /** When a trip is at a stop, in seconds from the start of the service day. */
    public record StopTime(int sequence, int arrivalSeconds) {
    }

    /** One row per code: platforms with the same code are at the same place. */
    public List<Stop> stops() {
        return jdbc.sql("SELECT DISTINCT ON (stop_code) stop_code, stop_name, stop_lat, stop_lon FROM stop ORDER BY stop_code, stop_id")
                .query(TimetableRepository::stop).list();
    }

    public Optional<Stop> stop(String code) {
        return jdbc.sql("SELECT stop_code, stop_name, stop_lat, stop_lon FROM stop WHERE stop_code = ? ORDER BY stop_id LIMIT 1")
                .param(code).query(TimetableRepository::stop).optional();
    }

    /** Lines without any trips in the timetable are left out. */
    public List<Line> lines() {
        return jdbc.sql("""
                        SELECT route_id, route_short_name, route_type, route_color FROM route r
                        WHERE EXISTS (SELECT FROM trip t WHERE t.route_id = r.route_id)
                        ORDER BY route_type, length(route_short_name), route_short_name, route_id
                        """)
                .query(TimetableRepository::line).list();
    }

    public Optional<Line> line(String routeId) {
        return jdbc.sql("SELECT route_id, route_short_name, route_type, route_color FROM route WHERE route_id = ?")
                .param(routeId).query(TimetableRepository::line).optional();
    }

    public List<Line> linesWithIds(Collection<String> routeIds) {
        return jdbc.sql("""
                        SELECT route_id, route_short_name, route_type, route_color FROM route WHERE route_id = ANY (CAST(:ids AS text[]))
                        ORDER BY route_type, length(route_short_name), route_short_name, route_id
                        """)
                .param("ids", routeIds.toArray(String[]::new)).query(TimetableRepository::line).list();
    }

    /** All lines with trips through this stop, on any day. */
    public Set<String> routeIdsAtStop(String code) {
        return jdbc.sql("""
                        SELECT DISTINCT t.route_id FROM stop s JOIN stop_time st USING (stop_id) JOIN trip t USING (trip_id)
                        WHERE s.stop_code = ?
                        """)
                .param(code).query(String.class).set();
    }

    /** The ids of the platforms with this code. */
    public Set<String> stopIds(String code) {
        return jdbc.sql("SELECT stop_id FROM stop WHERE stop_code = ?").param(code).query(String.class).set();
    }

    /** The line's directions (0, 1 or both), each with its most common destination. */
    public Map<Integer, String> directions(String routeId) {
        Map<Integer, String> headsigns = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT DISTINCT ON (direction_id) direction_id, trip_headsign FROM trip WHERE route_id = ?
                        GROUP BY direction_id, trip_headsign ORDER BY direction_id, count(*) DESC, trip_headsign
                        """)
                .param(routeId).query(rs -> {
                    headsigns.put(rs.getInt("direction_id"), rs.getString("trip_headsign"));
                });
        return headsigns;
    }

    /** The stops of {@link #usualRoute}, in travel order. Empty if the line doesn't run in this direction. */
    public List<Platform> route(String routeId, int direction, Instant now, String throughStopCode) {
        return usualRoute(routeId, direction, now, throughStopCode).map(route -> {
            Map<String, Stop> stops = new HashMap<>();
            jdbc.sql("SELECT * FROM stop WHERE stop_id = ANY (CAST(:ids AS text[]))")
                    .param("ids", route.stopIds().toArray(String[]::new))
                    .query(rs -> {
                        stops.put(rs.getString("stop_id"), stop(rs, 0));
                    });
            return route.stopIds().stream().map(id -> new Platform(id, stops.get(id))).toList();
        }).orElse(List.of());
    }

    /**
     * The route to show for a line: the most common one on this service day, or in the whole timetable if it doesn't
     * run that day. With a stop code, the most common route through that stop is preferred, because some lines
     * have branches. The trip is one of those that take this route.
     */
    public Optional<TripRoute> usualRoute(String routeId, int direction, Instant now, String throughStopCode) {
        return usualRoutes("t.route_id = :route AND t.direction_id = :direction",
                Map.of("route", routeId, "direction", direction), now, throughStopCode).stream().findFirst();
    }

    /** The usual route of every line in every direction. */
    public List<TripRoute> usualRoutes(Instant now) {
        return usualRoutes("true", Map.of(), now, null);
    }

    private List<TripRoute> usualRoutes(String condition, Map<String, ?> params, Instant now, String throughStopCode) {
        return jdbc.sql("""
                        WITH trips AS (
                            SELECT t.trip_id, t.route_id, t.direction_id, t.trip_headsign, t.shape_id,
                                   array_agg(st.stop_id ORDER BY st.stop_sequence) AS stop_ids,
                                   bool_or(s.stop_code = :through) AS through,
                                   EXISTS (SELECT FROM service_date sd WHERE sd.service_id = t.service_id AND sd.date = :day) AS runs
                            FROM trip t JOIN stop_time st USING (trip_id) JOIN stop s USING (stop_id)
                            WHERE %s
                            GROUP BY t.trip_id
                        ), routes AS (
                            SELECT route_id, direction_id, stop_ids, mode() WITHIN GROUP (ORDER BY shape_id) AS shape_id,
                                   min(trip_id) AS trip_id, min(trip_headsign) AS trip_headsign,
                                   bool_or(through) AS through, count(*) FILTER (WHERE runs) AS today, count(*) AS total
                            FROM trips GROUP BY route_id, direction_id, stop_ids
                        )
                        SELECT DISTINCT ON (route_id, direction_id) * FROM routes
                        ORDER BY route_id, direction_id, through DESC NULLS LAST, today DESC, total DESC, stop_ids
                        """.formatted(condition))
                .param("day", ServiceDay.at(now)).param("through", throughStopCode, Types.VARCHAR).params(params)
                .query(TimetableRepository::tripRoute).list();
    }

    /** The route of each of these trips. Unknown trips are left out. */
    public List<TripRoute> tripRoutes(Collection<String> tripIds) {
        return jdbc.sql("""
                        SELECT t.trip_id, t.route_id, t.direction_id, t.trip_headsign, t.shape_id,
                               array_agg(st.stop_id ORDER BY st.stop_sequence) AS stop_ids
                        FROM trip t JOIN stop_time st USING (trip_id)
                        WHERE t.trip_id = ANY (CAST(:ids AS text[])) GROUP BY t.trip_id
                        """)
                .param("ids", tripIds.toArray(String[]::new)).query(TimetableRepository::tripRoute).list();
    }

    /** The points of these paths, in order, by shape id. */
    public Map<String, List<Position>> shapes(Collection<String> shapeIds) {
        Map<String, List<Position>> shapes = new HashMap<>();
        jdbc.sql("SELECT shape_id, lat, lon FROM shape_point WHERE shape_id = ANY (CAST(:ids AS text[])) ORDER BY shape_id, seq")
                .param("ids", shapeIds.toArray(String[]::new))
                .query(rs -> {
                    shapes.computeIfAbsent(rs.getString(1), s -> new ArrayList<>()).add(new Position(rs.getDouble(2), rs.getDouble(3)));
                });
        return shapes;
    }

    /** Where these platforms are, by stop id. */
    public Map<String, Position> stopPositions(Collection<String> stopIds) {
        Map<String, Position> positions = new HashMap<>();
        jdbc.sql("SELECT stop_id, stop_lat, stop_lon FROM stop WHERE stop_id = ANY (CAST(:ids AS text[]))")
                .param("ids", stopIds.toArray(String[]::new))
                .query(rs -> {
                    positions.put(rs.getString(1), new Position(rs.getDouble(2), rs.getDouble(3)));
                });
        return positions;
    }

    public List<ScheduledArrival> arrivalsAtStop(String code, Instant from, Instant to) {
        return arrivals("st.stop_id IN (SELECT stop_id FROM stop WHERE stop_code = :code)", Map.of("code", code), from, to);
    }

    public List<ScheduledArrival> arrivalsOfLine(String routeId, int direction, Instant from, Instant to) {
        return arrivals("t.route_id = :route AND t.direction_id = :direction",
                Map.of("route", routeId, "direction", direction), from, to);
    }

    private List<ScheduledArrival> arrivals(String condition, Map<String, ?> params, Instant from, Instant to) {
        // From the day before, whose trips can run past midnight
        List<LocalDate> days = from.atZone(ServiceDay.SOFIA).toLocalDate().minusDays(1)
                .datesUntil(to.atZone(ServiceDay.SOFIA).toLocalDate().plusDays(1)).toList();
        return jdbc.sql("""
                        SELECT t.trip_id, r.route_id, r.route_short_name, r.route_type, r.route_color,
                               t.direction_id, t.trip_headsign, st.stop_id, day.start_s + st.arrival_s AS time
                        FROM unnest(CAST(:days AS date[]), CAST(:starts AS bigint[])) AS day (date, start_s)
                        JOIN service_date sd ON sd.date = day.date
                        JOIN trip t ON t.service_id = sd.service_id
                        JOIN route r ON r.route_id = t.route_id
                        JOIN stop_time st ON st.trip_id = t.trip_id
                        WHERE st.arrival_s BETWEEN :from - day.start_s AND :to - day.start_s AND\s""" + condition)
                .param("days", days.stream().map(LocalDate::toString).toArray(String[]::new))
                .param("starts", days.stream().map(d -> ServiceDay.start(d).getEpochSecond()).toArray(Long[]::new))
                .param("from", from.getEpochSecond()).param("to", to.getEpochSecond())
                .params(params)
                .query((rs, n) -> new ScheduledArrival(rs.getString("trip_id"), line(rs, n), rs.getInt("direction_id"),
                        rs.getString("trip_headsign"), rs.getString("stop_id"), Instant.ofEpochSecond(rs.getLong("time"))))
                .list();
    }

    /** The whole timetable of these trips: trip id, then stop id. */
    public Map<String, Map<String, StopTime>> stopTimes(Collection<String> tripIds) {
        Map<String, Map<String, StopTime>> times = new HashMap<>();
        if (tripIds.isEmpty()) return times;
        jdbc.sql("SELECT trip_id, stop_id, stop_sequence, arrival_s FROM stop_time WHERE trip_id = ANY (CAST(:ids AS text[]))")
                .param("ids", tripIds.toArray(String[]::new))
                .query(rs -> {
                    times.computeIfAbsent(rs.getString(1), t -> new HashMap<>())
                            .put(rs.getString(2), new StopTime(rs.getInt(3), rs.getInt(4)));
                });
        return times;
    }

    /** How many of these trips are not in the timetable. */
    public int countUnknownTrips(Collection<String> tripIds) {
        return jdbc.sql("""
                        SELECT count(*) FROM unnest(CAST(:ids AS text[])) AS id
                        WHERE NOT EXISTS (SELECT FROM trip WHERE trip_id = id)
                        """)
                .param("ids", tripIds.toArray(String[]::new))
                .query(Integer.class).single();
    }

    /** The code of each of these platforms. */
    public Map<String, String> stopCodes(Collection<String> stopIds) {
        Map<String, String> codes = new LinkedHashMap<>();
        jdbc.sql("SELECT stop_id, stop_code FROM stop WHERE stop_id = ANY (CAST(:ids AS text[]))")
                .param("ids", stopIds.toArray(String[]::new))
                .query(rs -> {
                    codes.put(rs.getString(1), rs.getString(2));
                });
        return codes;
    }

    private static Stop stop(ResultSet rs, int row) throws SQLException {
        return new Stop(rs.getString("stop_code"), rs.getString("stop_name"), rs.getDouble("stop_lat"), rs.getDouble("stop_lon"));
    }

    private static TripRoute tripRoute(ResultSet rs, int row) throws SQLException {
        return new TripRoute(rs.getString("trip_id"), rs.getString("route_id"), rs.getInt("direction_id"),
                rs.getString("trip_headsign"), rs.getString("shape_id"), List.of((String[]) rs.getArray("stop_ids").getArray()));
    }

    private static Line line(ResultSet rs, int row) throws SQLException {
        String color = rs.getString("route_color");
        return new Line(rs.getString("route_id"), rs.getString("route_short_name"),
                TransportType.ofGtfs(rs.getInt("route_type")), color == null ? null : "#" + color);
    }
}
