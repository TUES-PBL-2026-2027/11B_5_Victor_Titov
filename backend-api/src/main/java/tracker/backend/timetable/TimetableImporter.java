package tracker.backend.timetable;

import static tracker.backend.gtfs.GtfsZip.optional;
import static tracker.backend.gtfs.GtfsZip.required;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import tracker.backend.gtfs.GtfsFeedException;
import tracker.backend.gtfs.GtfsZip;
import tracker.backend.timetable.Directions.Pattern;
import tracker.backend.timetable.Directions.Position;

/** Replaces the timetable tables with the contents of a static GTFS ZIP. */
@Component
public class TimetableImporter {

    private static final Logger log = LoggerFactory.getLogger(TimetableImporter.class);
    private static final int METRO = 1;
    private static final int BUS = 3;
    private static final int TROLLEYBUS = 11;

    private record Route(String id, String shortName, String longName, int type, String color) {
    }

    private record Stop(String id, String code, String name, double lat, double lon) {
    }

    private record StopTime(int sequence, String stopId, int arrival, int departure) {
    }

    private record Trip(String id, Route route, String serviceId, String headsign, String shapeId, List<StopTime> times) {

        Pattern pattern() {
            return new Pattern(route.id(), times.stream().map(StopTime::stopId).toList());
        }
    }

    private final JdbcClient jdbc;
    private final DataSource dataSource;
    private final TimetableProperties properties;
    private final Clock clock;

    public TimetableImporter(JdbcClient jdbc, DataSource dataSource, TimetableProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
        this.properties = properties;
        this.clock = clock;
    }

    /** The timetable currently in the database, if any. */
    public Optional<TimetableImport> current() {
        return jdbc.sql("SELECT fingerprint, imported_at FROM timetable_import")
                .query((rs, n) -> new TimetableImport(rs.getString(1), rs.getTimestamp(2).toInstant()))
                .optional();
    }

    /**
     * Replaces everything in one transaction: readers see the old timetable until the new one is complete, and
     * keep it if anything fails. That is also why this uses DELETE, since TRUNCATE would block readers meanwhile.
     */
    @Transactional
    public TimetableImport replaceWith(GtfsZip zip, String fingerprint) {
        long start = System.nanoTime();
        Map<String, Route> routes = readRoutes(zip);
        Map<String, Stop> stops = readStops(zip);
        List<Trip> trips = readTrips(zip, routes, stops);
        Map<String, Set<LocalDate>> serviceDates = ServiceDates.read(zip);
        if (trips.isEmpty() || serviceDates.isEmpty()) {
            throw new GtfsFeedException("The timetable has no usable trips or dates");
        }

        for (String table : List.of("stop_time", "trip", "stop", "route", "shape_point", "service_date", "timetable_import")) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        Connection connection = DataSourceUtils.getConnection(dataSource); // the transaction's own connection
        Map<String, Long> rows = new LinkedHashMap<>();
        try {
            rows.put("routes", writeRoutes(connection, routes));
            rows.put("stops", writeStops(connection, trips, stops));
            rows.put("trips", writeTrips(connection, trips, stops));
            rows.put("stop times", writeStopTimes(connection, trips));
            rows.put("shape points", writeShapes(connection, zip));
            rows.put("service dates", writeServiceDates(connection, serviceDates));
        } catch (SQLException e) {
            throw new IllegalStateException("Could not write the timetable", e);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
        jdbc.sql("ANALYZE route, trip, stop, stop_time, shape_point, service_date").update();

        var imported = new TimetableImport(fingerprint, clock.instant());
        jdbc.sql("INSERT INTO timetable_import (fingerprint, imported_at) VALUES (?, ?)")
                .params(fingerprint, imported.importedAt().atOffset(ZoneOffset.UTC)).update();
        log.info("Imported a new timetable in {} ms: {}", (System.nanoTime() - start) / 1_000_000, rows);
        return imported;
    }

    private Map<String, Route> readRoutes(GtfsZip zip) {
        Map<String, Route> routes = new HashMap<>();
        zip.forEachRow("routes.txt", row -> {
            String id = required(row, "route_id");
            int type = Integer.parseInt(required(row, "route_type"));
            if (type == TROLLEYBUS && properties.electricBusRoutes().contains(id)) type = BUS;
            routes.put(id, new Route(id, optional(row, "route_short_name"), optional(row, "route_long_name"), type,
                    optional(row, "route_color")));
        });
        return routes;
    }

    private static Map<String, Stop> readStops(GtfsZip zip) {
        Map<String, Stop> stops = new HashMap<>();
        zip.forEachRow("stops.txt", row -> {
            String lat = optional(row, "stop_lat");
            String lon = optional(row, "stop_lon");
            if (lat == null || lon == null) return; // allowed for parts of a station, which trips don't use
            String id = required(row, "stop_id");
            stops.put(id, new Stop(id, optional(row, "stop_code"), optional(row, "stop_name"),
                    Double.parseDouble(lat), Double.parseDouble(lon)));
        });
        return stops;
    }

    /** Trips with their stop times in order. Rows that refer to an unknown line, trip or stop are left out. */
    private static List<Trip> readTrips(GtfsZip zip, Map<String, Route> routes, Map<String, Stop> stops) {
        Map<String, Trip> trips = new HashMap<>();
        int[] skipped = {0, 0};
        zip.forEachRow("trips.txt", row -> {
            Route route = routes.get(required(row, "route_id"));
            if (route == null) {
                skipped[0]++;
                return;
            }
            String id = required(row, "trip_id");
            trips.put(id, new Trip(id, route, required(row, "service_id"), optional(row, "trip_headsign"),
                    optional(row, "shape_id"), new ArrayList<>()));
        });
        zip.forEachRow("stop_times.txt", row -> {
            Trip trip = trips.get(required(row, "trip_id"));
            Stop stop = stops.get(required(row, "stop_id"));
            String arrival = optional(row, "arrival_time");
            String departure = optional(row, "departure_time");
            if (trip == null || stop == null || arrival == null && departure == null) {
                skipped[1]++;
                return;
            }
            trip.times().add(new StopTime(Integer.parseInt(required(row, "stop_sequence")), stop.id(),
                    seconds(arrival != null ? arrival : departure), seconds(departure != null ? departure : arrival)));
        });
        trips.values().removeIf(t -> t.times().isEmpty());
        trips.values().forEach(t -> t.times().sort(Comparator.comparingInt(StopTime::sequence)));
        if (skipped[0] + skipped[1] > 0) {
            log.warn("Left out {} trips of unknown lines and {} stop times without a known trip, stop or time",
                    skipped[0], skipped[1]);
        }
        return List.copyOf(trips.values());
    }

    private static long writeRoutes(Connection connection, Map<String, Route> routes) throws SQLException {
        try (var copy = new CopyWriter(connection, "route (route_id, route_short_name, route_long_name, route_type, route_color)")) {
            routes.values().forEach(r -> copy.add(r.id(), r.shortName(), r.longName(), r.type(), r.color()));
            return copy.rows();
        }
    }

    /** Only the stops that trips use. */
    private static long writeStops(Connection connection, List<Trip> trips, Map<String, Stop> stops) throws SQLException {
        Set<String> used = new HashSet<>();
        Set<String> metro = new HashSet<>();
        for (Trip trip : trips) {
            for (StopTime time : trip.times()) {
                used.add(time.stopId());
                if (trip.route().type() == METRO) metro.add(time.stopId());
            }
        }
        try (var copy = new CopyWriter(connection, "stop (stop_id, stop_code, stop_name, stop_lat, stop_lon)")) {
            for (String id : used) {
                Stop s = stops.get(id);
                String code = s.code() == null || metro.contains(id) ? id : "0".repeat(Math.max(0, 4 - s.code().length())) + s.code();
                copy.add(id, code, s.name() != null ? s.name() : code, s.lat(), s.lon());
            }
            return copy.rows();
        }
    }

    private static long writeTrips(Connection connection, List<Trip> trips, Map<String, Stop> stops) throws SQLException {
        Map<String, Position> positions = new HashMap<>();
        stops.values().forEach(s -> positions.put(s.id(), new Position(s.lat(), s.lon())));
        Map<Pattern, Integer> tripsPerPattern = new HashMap<>();
        trips.forEach(t -> tripsPerPattern.merge(t.pattern(), 1, Integer::sum));
        Map<Pattern, Integer> directions = Directions.assign(tripsPerPattern, positions);

        try (var copy = new CopyWriter(connection, "trip (trip_id, route_id, service_id, direction_id, trip_headsign, shape_id)")) {
            trips.forEach(t -> copy.add(t.id(), t.route().id(), t.serviceId(), directions.get(t.pattern()), t.headsign(), t.shapeId()));
            return copy.rows();
        }
    }

    private static long writeStopTimes(Connection connection, List<Trip> trips) throws SQLException {
        try (var copy = new CopyWriter(connection, "stop_time (trip_id, stop_sequence, stop_id, arrival_s, departure_s)")) {
            for (Trip trip : trips) {
                trip.times().forEach(t -> copy.add(trip.id(), t.sequence(), t.stopId(), t.arrival(), t.departure()));
            }
            return copy.rows();
        }
    }

    private static long writeShapes(Connection connection, GtfsZip zip) throws SQLException {
        try (var copy = new CopyWriter(connection, "shape_point (shape_id, seq, lat, lon)")) {
            zip.forEachRowIfPresent("shapes.txt", row -> copy.add(required(row, "shape_id"),
                    required(row, "shape_pt_sequence"), required(row, "shape_pt_lat"), required(row, "shape_pt_lon")));
            return copy.rows();
        }
    }

    private static long writeServiceDates(Connection connection, Map<String, Set<LocalDate>> serviceDates) throws SQLException {
        try (var copy = new CopyWriter(connection, "service_date (service_id, date)")) {
            serviceDates.forEach((service, dates) -> dates.forEach(date -> copy.add(service, date)));
            return copy.rows();
        }
    }

    /** "H:MM:SS" or "HH:MM:SS", where hours can exceed 23 for trips running past midnight. */
    private static int seconds(String time) {
        String[] parts = time.split(":");
        if (parts.length != 3) throw new GtfsFeedException("Bad time in stop_times.txt: " + time);
        return Integer.parseInt(parts[0]) * 3600 + Integer.parseInt(parts[1]) * 60 + Integer.parseInt(parts[2]);
    }
}
