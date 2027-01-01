package tracker.backend.line;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tracker.backend.alert.Alerts;
import tracker.backend.arrival.Arrival;
import tracker.backend.arrival.ArrivalCalculator;
import tracker.backend.arrival.ArrivalCalculator.Upcoming;
import tracker.backend.gtfs.VehiclePosition;
import tracker.backend.line.LineView.Direction;
import tracker.backend.line.LineView.StopArrivals;
import tracker.backend.line.LineView.Vehicle;
import tracker.backend.live.LiveData;
import tracker.backend.live.LiveFeeds;
import tracker.backend.timetable.TimetableRepository;

@Service
public class LineViews {

    /** Far enough ahead to show the first trip tomorrow. */
    private static final Duration AHEAD = Duration.ofHours(24);
    private static final int ARRIVALS_PER_STOP = 3;

    private final TimetableRepository timetable;
    private final LiveFeeds liveFeeds;
    private final ArrivalCalculator calculator;
    private final Alerts alerts;
    private final Clock clock;

    public LineViews(TimetableRepository timetable, LiveFeeds liveFeeds, ArrivalCalculator calculator, Alerts alerts, Clock clock) {
        this.timetable = timetable;
        this.liveFeeds = liveFeeds;
        this.calculator = calculator;
        this.alerts = alerts;
        this.clock = clock;
    }

    /**
     * Empty if the line doesn't exist or doesn't run in this direction. Repeatable read, so that all queries see the
     * same timetable even if a new one arrives in between.
     *
     * @param stopCode a stop that should be among the stops if the line has branches, or null
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<LineView> find(String routeId, int direction, String stopCode) {
        Map<Integer, String> directions = timetable.directions(routeId);
        if (!directions.containsKey(direction)) return Optional.empty();
        return timetable.line(routeId).map(line -> {
            Instant now = clock.instant();
            LiveData live = liveFeeds.current();
            List<Upcoming> upcoming = calculator.upcoming(timetable.arrivalsOfLine(routeId, direction,
                    now.minus(ArrivalCalculator.MAX_DELAY), now.plus(AHEAD)), live, now);

            Map<String, List<Arrival>> byStop = new HashMap<>();
            for (Upcoming u : upcoming) {
                List<Arrival> arrivals = byStop.computeIfAbsent(u.scheduled().stopId(), s -> new ArrayList<>());
                if (arrivals.size() < ARRIVALS_PER_STOP) arrivals.add(u.arrival());
            }
            return new LineView(line, direction, live.updatedAt(),
                    directions.entrySet().stream().map(d -> new Direction(d.getKey(), d.getValue())).toList(),
                    timetable.route(routeId, direction, now, stopCode).stream()
                            .map(p -> new StopArrivals(p.stop(), byStop.getOrDefault(p.stopId(), List.of()))).toList(),
                    vehicles(routeId, direction, live), alerts.ofLine(routeId, live));
        });
    }

    private List<Vehicle> vehicles(String routeId, int direction, LiveData live) {
        List<VehiclePosition> onLine = live.vehicles().values().stream().filter(v -> v.routeId().equals(routeId)).toList();
        Map<String, String> headsigns = timetable.headsigns(onLine.stream().map(VehiclePosition::tripId).toList(), direction);
        Map<String, String> codes = timetable.stopCodes(onLine.stream().map(VehiclePosition::nextStopId).toList());
        return onLine.stream()
                .filter(v -> headsigns.containsKey(v.tripId()))
                .map(v -> new Vehicle(v.vehicleId(), v.tripId(), headsigns.get(v.tripId()), v.lat(), v.lon(),
                        codes.get(v.nextStopId()), v.reportedAt()))
                .sorted(Comparator.comparing(Vehicle::vehicleId))
                .toList();
    }
}
