package tracker.backend.arrival;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import tracker.backend.gtfs.StopPrediction;
import tracker.backend.gtfs.TripPrediction;
import tracker.backend.live.LiveData;
import tracker.backend.timetable.ScheduledArrival;
import tracker.backend.timetable.TimetableRepository;
import tracker.backend.timetable.TimetableRepository.StopTime;

/** Combines the timetable with live data into the arrivals still to come. */
@Component
public class ArrivalCalculator {

    /** How long ago an arrival can be scheduled and still be on its way. */
    public static final Duration MAX_DELAY = Duration.ofHours(3);
    /** A vehicle that should have arrived by now is shown for this long, unless it is reported as arrived. */
    private static final Duration OVERDUE = Duration.ofMinutes(1);
    /** Predictions don't say which day they are for. Runs of the same trip are a day apart, so this tells them apart. */
    private static final Duration SAME_RUN = Duration.ofHours(12);

    /** An arrival together with the timetable entry it comes from. */
    public record Upcoming(ScheduledArrival scheduled, Arrival arrival) {
    }

    private record GtfsTime(Instant time, boolean predicted) {
    }

    private final TrafficPredictor traffic;
    private final TimetableRepository timetable;

    public ArrivalCalculator(TrafficPredictor traffic, TimetableRepository timetable) {
        this.traffic = traffic;
        this.timetable = timetable;
    }

    /** Soonest first. */
    public List<Upcoming> upcoming(List<ScheduledArrival> scheduled, LiveData live, Instant now) {
        Set<String> unlisted = new HashSet<>();
        for (ScheduledArrival s : scheduled) {
            TripPrediction prediction = predictionFor(s, live);
            if (prediction != null && find(s.stopId(), prediction).isEmpty()) unlisted.add(s.tripId());
        }
        Map<String, Map<String, StopTime>> tripTimes = timetable.stopTimes(unlisted);
        return scheduled.stream()
                .map(s -> upcoming(s, live, tripTimes.getOrDefault(s.tripId(), Map.of()), now))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing((Upcoming u) -> u.arrival().trafficTime()).thenComparing(u -> u.arrival().tripId()))
                .toList();
    }

    private Upcoming upcoming(ScheduledArrival scheduled, LiveData live, Map<String, StopTime> tripTimes, Instant now) {
        TripPrediction prediction = predictionFor(scheduled, live);
        GtfsTime gtfs = prediction == null ? new GtfsTime(scheduled.time(), false) : gtfsTime(scheduled, prediction, tripTimes);
        if (gtfs == null || gtfs.time().isBefore(gtfs.predicted() ? now.minus(OVERDUE) : now)) return null;

        Optional<Instant> withTraffic = traffic.predict(scheduled, gtfs.time());
        return new Upcoming(scheduled, new Arrival(scheduled.tripId(), scheduled.headsign(), gtfs.time(),
                withTraffic.orElse(gtfs.time()), withTraffic.isPresent(),
                gtfs.predicted() && live.isLive(scheduled.tripId())));
    }

    /** Null if the vehicle won't come (any more). */
    private static GtfsTime gtfsTime(ScheduledArrival scheduled, TripPrediction prediction, Map<String, StopTime> tripTimes) {
        if (prediction.canceled()) return null;
        Optional<StopPrediction> listed = find(scheduled.stopId(), prediction);
        if (listed.isEmpty()) return unlistedTime(scheduled, prediction, tripTimes);
        if (listed.get().skipped()) return null;
        return listed.get().time() != null ? new GtfsTime(listed.get().time(), true) : new GtfsTime(scheduled.time(), false);
    }

    /**
     * The time at a stop the prediction doesn't list. Stops before the listed ones have been passed. Sofia sometimes
     * also leaves out the last stops of a trip: as the GTFS-Realtime standard says, the delay at the stop before
     * then applies to them too.
     */
    private static GtfsTime unlistedTime(ScheduledArrival scheduled, TripPrediction prediction, Map<String, StopTime> tripTimes) {
        StopTime here = tripTimes.get(scheduled.stopId());
        if (here == null || prediction.stops().isEmpty()) return new GtfsTime(scheduled.time(), false);
        boolean passed = true;
        GtfsTime time = new GtfsTime(scheduled.time(), false);
        for (StopPrediction stop : prediction.stops()) { // in travel order, so the last match is the nearest before this stop
            StopTime earlier = tripTimes.get(stop.stopId());
            if (earlier == null || earlier.sequence() > here.sequence()) continue;
            passed = false;
            if (stop.time() != null) {
                time = new GtfsTime(stop.time().plusSeconds(here.arrivalSeconds() - earlier.arrivalSeconds()), true);
            }
        }
        return passed ? null : time;
    }

    private static Optional<StopPrediction> find(String stopId, TripPrediction prediction) {
        return prediction.stops().stream().filter(s -> s.stopId().equals(stopId)).findFirst();
    }

    private static TripPrediction predictionFor(ScheduledArrival scheduled, LiveData live) {
        TripPrediction prediction = live.predictions().get(scheduled.tripId());
        return prediction != null && isForThisRun(prediction, scheduled) ? prediction : null;
    }

    private static boolean isForThisRun(TripPrediction prediction, ScheduledArrival scheduled) {
        return Duration.between(scheduled.time(), firstTime(prediction)).abs().compareTo(SAME_RUN) < 0;
    }

    private static Instant firstTime(TripPrediction prediction) {
        return prediction.stops().stream().map(StopPrediction::time).filter(Objects::nonNull).findFirst()
                .orElse(prediction.updatedAt());
    }
}
