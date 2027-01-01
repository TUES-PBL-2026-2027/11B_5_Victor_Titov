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
import tracker.backend.gtfs.VehiclePosition;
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
    /** Live data doesn't say which day it is for. Runs of the same trip are a day apart, so this tells them apart. */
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
            boolean listed = prediction != null && find(s.stopId(), prediction).isPresent();
            if (!listed && (prediction != null || vehicleFor(s, live) != null)) unlisted.add(s.tripId());
        }
        Map<String, Map<String, StopTime>> tripTimes = timetable.stopTimes(unlisted);
        return scheduled.stream()
                .map(s -> upcoming(s, predictionFor(s, live), vehicleFor(s, live), tripTimes.getOrDefault(s.tripId(), Map.of()), now))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing((Upcoming u) -> u.arrival().trafficTime()).thenComparing(u -> u.arrival().tripId()))
                .toList();
    }

    private Upcoming upcoming(ScheduledArrival scheduled, TripPrediction prediction, VehiclePosition vehicle,
                              Map<String, StopTime> tripTimes, Instant now) {
        GtfsTime gtfs = prediction == null && vehicle == null ? new GtfsTime(scheduled.time(), false)
                : gtfsTime(scheduled, prediction, vehicle, tripTimes, now);
        if (gtfs == null || gtfs.time().isBefore(gtfs.predicted() ? now.minus(OVERDUE) : now)) return null;

        Optional<Instant> withTraffic = traffic.predict(scheduled, gtfs.time());
        return new Upcoming(scheduled, new Arrival(scheduled.tripId(), scheduled.headsign(), gtfs.time(),
                withTraffic.orElse(gtfs.time()), withTraffic.isPresent(), gtfs.predicted() && vehicle != null));
    }

    /** Null if the vehicle won't come (any more). */
    private static GtfsTime gtfsTime(ScheduledArrival scheduled, TripPrediction prediction, VehiclePosition vehicle,
                                     Map<String, StopTime> tripTimes, Instant now) {
        if (prediction == null) return unlistedTime(scheduled, List.of(), vehicle, tripTimes, now);
        if (prediction.canceled()) return null;
        Optional<StopPrediction> listed = find(scheduled.stopId(), prediction);
        if (listed.isEmpty()) return unlistedTime(scheduled, prediction.stops(), vehicle, tripTimes, now);
        if (listed.get().skipped()) return null;
        return listed.get().time() != null ? new GtfsTime(listed.get().time(), true) : new GtfsTime(scheduled.time(), false);
    }

    /**
     * The time at a stop that isn't predicted. Usually the vehicle has passed it, but Sofia's feed sometimes leaves
     * out the last stops of a trip, all stops up to somewhere in the middle, or the whole trip as it starts. So
     * what counts is which stop the vehicle is heading to.
     */
    private static GtfsTime unlistedTime(ScheduledArrival scheduled, List<StopPrediction> predicted, VehiclePosition vehicle,
                                         Map<String, StopTime> tripTimes, Instant now) {
        var timetable = new GtfsTime(scheduled.time(), false);
        StopTime here = tripTimes.get(scheduled.stopId());
        if (here == null) return timetable;
        StopTime next = vehicle == null ? null : tripTimes.get(vehicle.nextStopId());
        if (next != null && here.sequence() < next.sequence()) {
            // A vehicle waiting at its first stop is already reported as heading to the second
            boolean waiting = !scheduled.time().isBefore(now)
                    && tripTimes.values().stream().noneMatch(t -> t.sequence() < here.sequence());
            return waiting ? new GtfsTime(scheduled.time(), true) : null;
        }

        // As the GTFS-Realtime standard says, the delay at the nearest predicted stop before this one applies here too
        StopPrediction before = null;
        for (StopPrediction stop : predicted) { // in travel order
            StopTime time = tripTimes.get(stop.stopId());
            if (stop.time() != null && time != null && time.sequence() < here.sequence()) before = stop;
        }
        if (before != null) {
            int secondsFromThere = here.arrivalSeconds() - tripTimes.get(before.stopId()).arrivalSeconds();
            return new GtfsTime(before.time().plusSeconds(secondsFromThere), true);
        }
        if (vehicle == null) return timetable;
        if (next == null) return null;
        // No delay is known, but it is at least the time since the vehicle should have reached its next stop
        Instant nextScheduled = scheduled.time().minusSeconds(here.arrivalSeconds() - next.arrivalSeconds());
        Duration late = Duration.between(nextScheduled, now);
        return new GtfsTime(late.isNegative() ? scheduled.time() : scheduled.time().plus(late), true);
    }

    private static Optional<StopPrediction> find(String stopId, TripPrediction prediction) {
        return prediction.stops().stream().filter(s -> s.stopId().equals(stopId)).findFirst();
    }

    private static TripPrediction predictionFor(ScheduledArrival scheduled, LiveData live) {
        TripPrediction prediction = live.predictions().get(scheduled.tripId());
        return prediction != null && isSameRun(firstTime(prediction), scheduled) ? prediction : null;
    }

    private static VehiclePosition vehicleFor(ScheduledArrival scheduled, LiveData live) {
        VehiclePosition vehicle = live.vehicles().get(scheduled.tripId());
        return vehicle != null && isSameRun(vehicle.reportedAt(), scheduled) ? vehicle : null;
    }

    private static boolean isSameRun(Instant time, ScheduledArrival scheduled) {
        return Duration.between(scheduled.time(), time).abs().compareTo(SAME_RUN) < 0;
    }

    private static Instant firstTime(TripPrediction prediction) {
        return prediction.stops().stream().map(StopPrediction::time).filter(Objects::nonNull).findFirst()
                .orElse(prediction.updatedAt());
    }
}
