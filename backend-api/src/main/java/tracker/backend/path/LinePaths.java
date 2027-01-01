package tracker.backend.path;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tracker.backend.timetable.ServiceDay;
import tracker.backend.timetable.TimetableImport;
import tracker.backend.timetable.TimetableImporter;
import tracker.backend.timetable.TimetableRepository;
import tracker.backend.timetable.TimetableRepository.TripRoute;

/** The routes to draw: for each line and direction, the same one whose stops the line view shows. */
@Service
public class LinePaths {

    /** Metres. Not visible on a map, but leaves only a fifth of the points. */
    private static final double TOLERANCE = 2;

    private record Cache(Optional<TimetableImport> timetable, LocalDate day, List<LinePath> paths) {
    }

    private final TimetableRepository timetable;
    private final TimetableImporter importer;
    private final TripPaths tripPaths;
    private final Clock clock;
    private volatile Cache all;

    public LinePaths(TimetableRepository timetable, TimetableImporter importer, TripPaths tripPaths, Clock clock) {
        this.timetable = timetable;
        this.importer = importer;
        this.tripPaths = tripPaths;
        this.clock = clock;
    }

    /** All lines in all directions. Calculated once per day and timetable. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public synchronized List<LinePath> all() {
        Instant now = clock.instant();
        LocalDate day = ServiceDay.at(now);
        Optional<TimetableImport> loaded = importer.current();
        if (all == null || !all.day().equals(day) || !all.timetable().equals(loaded)) {
            all = new Cache(loaded, day, draw(timetable.usualRoutes(now)));
        }
        return all.paths();
    }

    /** Empty if the line doesn't run in this direction. For the stop code, see {@link TimetableRepository#usualRoute}. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<LinePath> find(String routeId, int direction, String stopCode) {
        return timetable.usualRoute(routeId, direction, clock.instant(), stopCode).map(route -> draw(List.of(route)).getFirst());
    }

    private List<LinePath> draw(List<TripRoute> routes) {
        Map<String, TripPath> paths = tripPaths.build(routes);
        return routes.stream().map(r -> new LinePath(r.routeId(), r.direction(), paths.get(r.tripId()).simplified(TOLERANCE).stream()
                .map(p -> new double[] {rounded(p.lat()), rounded(p.lon())}).toList())).toList();
    }

    /** 5 decimals are about a metre. */
    private static double rounded(double degrees) {
        return Math.round(degrees * 1e5) / 1e5;
    }
}
