package tracker.backend.arrival;

import java.time.Instant;
import java.util.Optional;

import tracker.backend.timetable.ScheduledArrival;

/** Predicts arrivals from the speeds on the roads. */
public interface TrafficPredictor {

    /** Empty if traffic says nothing about this arrival, e.g. for the metro. */
    Optional<Instant> predict(ScheduledArrival arrival, Instant gtfsTime);
}
