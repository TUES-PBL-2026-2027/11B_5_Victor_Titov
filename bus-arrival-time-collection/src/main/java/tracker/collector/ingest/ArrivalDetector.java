package tracker.collector.ingest;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import tracker.collector.gtfs.realtime.RealtimeFeed;
import tracker.collector.gtfs.realtime.StopPrediction;
import tracker.collector.gtfs.realtime.TripPrediction;

/**
 * Turns successive trip-update feeds into actual arrivals.
 *
 * <p>Each trip lists only the stops it has not reached yet, and a stop drops off the list when the
 * vehicle gets there (checked against GPS: the vehicle is a median of 8 m from the stop at that point).
 * So a stop that disappears between two feeds is an arrival, at the last time predicted for it.
 * That time is kept within the two feeds' timestamps, since the vehicle arrived between them.
 *
 * <p>A trip that disappears entirely has finished: its remaining stop (the terminus) counts as
 * reached if it was due. Stops whose last prediction was still well in the future are ignored in
 * both cases; they were skipped or cancelled, not reached.
 *
 * <p>Not thread-safe; one instance is fed by one polling loop.
 */
public class ArrivalDetector {

    /** How far after the feed time a disappeared stop may still have been predicted and count as reached. */
    static final Duration DUE_TOLERANCE = Duration.ofMinutes(2);

    public record DetectedArrival(String tripId, String routeId, String stopId, String vehicleId, Instant arrivedAt) {
    }

    private static final class TripState {
        final String routeId;
        Map<String, Instant> pendingStops;
        String vehicleId;

        TripState(String routeId) {
            this.routeId = routeId;
        }
    }

    private final Map<String, TripState> trips = new HashMap<>();
    private Instant lastFeedTime;

    /**
     * @param feed          the latest trip-updates feed
     * @param vehicleByTrip vehicle id serving each trip, from the vehicle-positions feed
     * @return arrivals since the previous feed; empty for the first feed and for a feed already seen
     */
    public List<DetectedArrival> process(RealtimeFeed<TripPrediction> feed, Map<String, String> vehicleByTrip) {
        Instant now = feed.timestamp() != null ? feed.timestamp() : Instant.now();
        if (lastFeedTime != null && !now.isAfter(lastFeedTime)) {
            return List.of(); // the server hasn't published a newer feed yet
        }
        Instant previous = lastFeedTime;
        lastFeedTime = now;

        List<DetectedArrival> arrivals = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (TripPrediction trip : feed.entities()) {
            seen.add(trip.tripId());
            Map<String, Instant> upcoming = new LinkedHashMap<>();
            for (StopPrediction stop : trip.stops()) upcoming.put(stop.stopId(), stop.arrivalTime());

            TripState state = trips.computeIfAbsent(trip.tripId(), id -> new TripState(trip.routeId()));
            String vehicle = vehicleByTrip.get(trip.tripId());
            if (vehicle != null) state.vehicleId = vehicle;

            if (state.pendingStops != null && previous != null) {
                state.pendingStops.forEach((stopId, predicted) -> {
                    if (!upcoming.containsKey(stopId)) {
                        reached(trip.tripId(), state, stopId, predicted, previous, now).ifPresent(arrivals::add);
                    }
                });
            }
            state.pendingStops = upcoming;
        }

        for (Iterator<Map.Entry<String, TripState>> it = trips.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (seen.contains(entry.getKey())) continue;
            TripState state = entry.getValue();
            if (previous != null && state.pendingStops != null) {
                state.pendingStops.forEach((stopId, predicted) ->
                        reached(entry.getKey(), state, stopId, predicted, previous, now).ifPresent(arrivals::add));
            }
            it.remove();
        }
        return arrivals;
    }

    private static Optional<DetectedArrival> reached(String tripId, TripState state, String stopId,
                                                     Instant predicted, Instant previous, Instant now) {
        if (predicted.isAfter(now.plus(DUE_TOLERANCE))) {
            return Optional.empty();
        }
        Instant arrivedAt = predicted.isBefore(previous) ? previous : predicted.isAfter(now) ? now : predicted;
        return Optional.of(new DetectedArrival(tripId, state.routeId, stopId, state.vehicleId, arrivedAt));
    }

    /** Number of trips currently being tracked. */
    public int trackedTrips() {
        return trips.size();
    }
}
