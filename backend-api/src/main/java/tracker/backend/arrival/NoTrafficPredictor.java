package tracker.backend.arrival;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import tracker.backend.timetable.ScheduledArrival;

/** Placeholder until traffic predictions are built: every arrival then reports the GTFS time as its traffic time. */
@Component
class NoTrafficPredictor implements TrafficPredictor {

    @Override
    public Optional<Instant> predict(ScheduledArrival arrival, Instant gtfsTime) {
        return Optional.empty();
    }
}
