package tracker.backend.line;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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
import tracker.backend.line.LineView.Direction;
import tracker.backend.line.LineView.StopArrivals;
import tracker.backend.live.LiveData;
import tracker.backend.live.LiveFeeds;
import tracker.backend.timetable.TimetableRepository;
import tracker.backend.vehicle.Vehicles;

@Service
public class LineViews {

    /** Far enough ahead to show the first trip tomorrow. */
    private static final Duration AHEAD = Duration.ofHours(24);
    private static final int ARRIVALS_PER_STOP = 3;

    private final TimetableRepository timetable;
    private final LiveFeeds liveFeeds;
    private final ArrivalCalculator calculator;
    private final Vehicles vehicles;
    private final Alerts alerts;
    private final Clock clock;

    public LineViews(TimetableRepository timetable, LiveFeeds liveFeeds, ArrivalCalculator calculator, Vehicles vehicles,
                     Alerts alerts, Clock clock) {
        this.timetable = timetable;
        this.liveFeeds = liveFeeds;
        this.calculator = calculator;
        this.vehicles = vehicles;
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
                    vehicles.ofLine(routeId, direction, live), alerts.ofLine(routeId, live));
        });
    }
}
