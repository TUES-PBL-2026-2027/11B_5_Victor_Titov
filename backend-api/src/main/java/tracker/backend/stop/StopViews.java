package tracker.backend.stop;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
import tracker.backend.live.LiveData;
import tracker.backend.live.LiveFeeds;
import tracker.backend.stop.StopView.LineArrivals;
import tracker.backend.timetable.Line;
import tracker.backend.timetable.TimetableRepository;

@Service
public class StopViews {

    /** Far enough ahead to show a line's first trip tomorrow. */
    private static final Duration AHEAD = Duration.ofHours(24);
    private static final int ARRIVALS_PER_LINE = 5;

    private record LineDirection(Line line, int direction) {
    }

    private final TimetableRepository timetable;
    private final LiveFeeds liveFeeds;
    private final ArrivalCalculator calculator;
    private final Alerts alerts;
    private final Clock clock;

    public StopViews(TimetableRepository timetable, LiveFeeds liveFeeds, ArrivalCalculator calculator, Alerts alerts, Clock clock) {
        this.timetable = timetable;
        this.liveFeeds = liveFeeds;
        this.calculator = calculator;
        this.alerts = alerts;
        this.clock = clock;
    }

    /** Repeatable read, so that all queries see the same timetable even if a new one arrives in between. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<StopView> find(String code) {
        return timetable.stop(code).map(stop -> {
            Instant now = clock.instant();
            LiveData live = liveFeeds.current();
            List<Upcoming> upcoming = calculator.upcoming(
                    timetable.arrivalsAtStop(code, now.minus(ArrivalCalculator.MAX_DELAY), now.plus(AHEAD)), live, now);

            Map<LineDirection, List<Arrival>> byLine = new LinkedHashMap<>();
            for (Upcoming u : upcoming) {
                List<Arrival> arrivals = byLine.computeIfAbsent(
                        new LineDirection(u.scheduled().line(), u.scheduled().direction()), l -> new ArrayList<>());
                if (arrivals.size() < ARRIVALS_PER_LINE) arrivals.add(u.arrival());
            }
            return new StopView(stop, live.updatedAt(), byLine.entrySet().stream()
                    .map(e -> new LineArrivals(e.getKey().line(), e.getKey().direction(), e.getValue())).toList(),
                    alerts.atStop(code, live));
        });
    }
}
