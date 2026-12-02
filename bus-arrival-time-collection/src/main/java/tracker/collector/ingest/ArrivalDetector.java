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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
 * <p>A trip that is missing from {@value #MISSED_FEEDS_TO_FINISH} feeds in a row has finished: its
 * remaining stop (the terminus) counts as reached if it was due when the trip disappeared. Stops
 * still predicted well in the future, stops marked skipped, and cancelled trips never count.
 *
 * <p>Guards against a misbehaving feed: duplicate or empty trip ids are ignored, a feed that suddenly
 * lists fewer than half of the tracked trips is treated as broken and skipped, and a feed timestamp
 * that jumps back restarts tracking instead of blocking it.
 *
 * <p>Each trip's stops are reached only once. The feed sometimes drops a stop, lists it again and
 * drops it again a minute later, or loses a whole trip for a few feeds and brings it back with stops
 * it already passed. So every stop a trip reached is remembered for {@link #REACHED_MEMORY}, even
 * after the trip itself stops being tracked, and only its first detection counts.
 *
 * <p>Known limitation: a trip that lists the same stop twice (loop routes) only has one visit
 * detected. Sofia has no such trips; a warning is logged if one appears.
 *
 * <p>Not thread-safe; one instance is fed by one polling loop.
 */
public class ArrivalDetector {

    private static final Logger log = LoggerFactory.getLogger(ArrivalDetector.class);

    /** How far after the feed time a disappeared stop may still have been predicted and count as reached. */
    static final Duration DUE_TOLERANCE = Duration.ofMinutes(2);
    /** A feed timestamp this far behind the last one means the server's clock jumped back. */
    static final Duration CLOCK_JUMP = Duration.ofMinutes(1);
    /** Feeds in a row a trip must be missing from before it counts as finished. */
    static final int MISSED_FEEDS_TO_FINISH = 2;
    /** With at least this many trips tracked, a feed listing fewer than half of them looks broken. */
    static final int MIN_TRIPS_FOR_BROKEN_FEED_CHECK = 50;
    /** Broken-looking feeds in a row after which the feed is believed and tracking restarts. */
    static final int MAX_BROKEN_FEEDS = 8;
    /**
     * How long the stops a trip has reached are remembered. Long enough to outlast any trip, short
     * enough to forget them before the same trip id runs again the next day.
     */
    static final Duration REACHED_MEMORY = Duration.ofHours(4);

    public record DetectedArrival(String tripId, String routeId, String stopId, String vehicleId, Instant arrivedAt) {
    }

    private static final class TripState {
        final String routeId;
        Map<String, Instant> pendingStops = Map.of();
        String vehicleId;
        /** Timestamp of the last feed that listed this trip. */
        Instant lastSeen;
        /** Timestamp of the first feed that didn't, or null while the trip is listed. */
        Instant firstMissed;
        int missedFeeds;
        boolean warnedRepeatedStop;

        TripState(String routeId) {
            this.routeId = routeId;
        }
    }

    /** Stops each trip has reached, with the feed time of its latest arrival. Outlives {@link TripState}. */
    private static final class ReachedStops {
        final Set<String> stopIds = new HashSet<>();
        Instant lastReached;
    }

    private final Map<String, TripState> trips = new HashMap<>();
    private final Map<String, ReachedStops> reachedByTrip = new HashMap<>();
    private long repeatsIgnored;
    private Instant lastFeedTime;
    private int brokenFeedsInARow;
    private boolean warnedBadTripIds;

    /** Whether {@link #process} would look at this feed: false for one already seen. */
    public boolean isNew(RealtimeFeed<?> feed) {
        Instant t = feedTime(feed);
        return lastFeedTime == null || t.isAfter(lastFeedTime) || t.isBefore(lastFeedTime.minus(CLOCK_JUMP));
    }

    /**
     * @param feed          the latest trip-updates feed
     * @param vehicleByTrip vehicle id serving each trip, from the vehicle-positions feed
     * @return arrivals since the previous feed; empty for the first feed and for a feed already seen
     */
    public List<DetectedArrival> process(RealtimeFeed<TripPrediction> feed, Map<String, String> vehicleByTrip) {
        Instant now = feedTime(feed);
        if (lastFeedTime != null && now.isBefore(lastFeedTime.minus(CLOCK_JUMP))) {
            log.warn("Feed time went back from {} to {}; restarting arrival tracking", lastFeedTime, now);
            restart();
        }
        if (lastFeedTime != null && !now.isAfter(lastFeedTime)) {
            return List.of(); // the server hasn't published a newer feed yet
        }

        Map<String, TripPrediction> current = onePerTrip(feed.entities());
        if (looksBroken(current)) {
            if (++brokenFeedsInARow <= MAX_BROKEN_FEEDS) {
                log.warn("Feed at {} lists only {} of {} tracked trips; skipping it as broken",
                        now, countTracked(current), trips.size());
                return List.of();
            }
            log.warn("Feed has listed few of the tracked trips {} times in a row; believing it and restarting tracking",
                    brokenFeedsInARow);
            restart();
        }
        brokenFeedsInARow = 0;

        lastFeedTime = now;
        List<DetectedArrival> arrivals = new ArrayList<>();
        for (TripPrediction trip : current.values()) {
            if (trip.canceled()) {
                trips.remove(trip.tripId()); // its stops won't be served
                continue;
            }
            TripState state = trips.computeIfAbsent(trip.tripId(), id -> new TripState(trip.routeId()));
            String vehicle = vehicleByTrip.get(trip.tripId());
            if (vehicle != null) state.vehicleId = vehicle;

            Map<String, Instant> upcoming = new LinkedHashMap<>();
            Set<String> skipped = new HashSet<>();
            boolean repeatedStop = false;
            for (StopPrediction stop : trip.stops()) {
                if (stop.status() == StopPrediction.Status.SKIPPED) {
                    skipped.add(stop.stopId());
                } else if (upcoming.containsKey(stop.stopId())) {
                    repeatedStop = true; // keep the first (next) visit
                } else {
                    // without a new prediction, keep the last one known
                    Instant predicted = stop.arrivalTime() != null ? stop.arrivalTime() : state.pendingStops.get(stop.stopId());
                    upcoming.put(stop.stopId(), predicted);
                }
            }
            if (repeatedStop && !state.warnedRepeatedStop) {
                state.warnedRepeatedStop = true;
                log.warn("Trip {} lists the same stop more than once; only one visit per stop will be detected", trip.tripId());
            }

            if (state.lastSeen != null) {
                for (var pending : state.pendingStops.entrySet()) {
                    if (!upcoming.containsKey(pending.getKey()) && !skipped.contains(pending.getKey())) {
                        reached(trip.tripId(), state, pending.getKey(), pending.getValue(), state.lastSeen, now)
                                .filter(a -> firstVisit(a, now))
                                .ifPresent(arrivals::add);
                    }
                }
            }
            state.pendingStops = upcoming;
            state.lastSeen = now;
            state.firstMissed = null;
            state.missedFeeds = 0;
        }

        for (Iterator<Map.Entry<String, TripState>> it = trips.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (current.containsKey(entry.getKey())) continue;
            TripState state = entry.getValue();
            if (state.firstMissed == null) state.firstMissed = now;
            if (++state.missedFeeds < MISSED_FEEDS_TO_FINISH) continue;
            // Finished: it disappeared between lastSeen and firstMissed
            for (var pending : state.pendingStops.entrySet()) {
                reached(entry.getKey(), state, pending.getKey(), pending.getValue(), state.lastSeen, state.firstMissed)
                        .filter(a -> firstVisit(a, now))
                        .ifPresent(arrivals::add);
            }
            it.remove();
        }

        Instant forgetBefore = now.minus(REACHED_MEMORY);
        reachedByTrip.values().removeIf(r -> r.lastReached.isBefore(forgetBefore));
        return arrivals;
    }

    /** Number of trips currently being tracked. */
    public int trackedTrips() {
        return trips.size();
    }

    /** Arrivals not reported because that trip had already reached that stop, since this detector was created. */
    public long repeatsIgnored() {
        return repeatsIgnored;
    }

    /** Records the arrival's trip reaching its stop; false if it had already reached it. */
    private boolean firstVisit(DetectedArrival arrival, Instant now) {
        ReachedStops reached = reachedByTrip.computeIfAbsent(arrival.tripId(), id -> new ReachedStops());
        reached.lastReached = now;
        if (reached.stopIds.add(arrival.stopId())) return true;
        repeatsIgnored++;
        return false;
    }

    /** Drops empty trip ids and keeps the first entity of any duplicated trip id. */
    private Map<String, TripPrediction> onePerTrip(List<TripPrediction> entities) {
        Map<String, TripPrediction> byTrip = new LinkedHashMap<>();
        int ignored = 0;
        for (TripPrediction t : entities) {
            if (t.tripId() == null || t.tripId().isEmpty() || byTrip.putIfAbsent(t.tripId(), t) != null) ignored++;
        }
        if (ignored > 0 && !warnedBadTripIds) {
            warnedBadTripIds = true;
            log.warn("Ignoring {} trip updates with an empty or duplicated trip id (logged once)", ignored);
        }
        return byTrip;
    }

    private boolean looksBroken(Map<String, TripPrediction> current) {
        return trips.size() >= MIN_TRIPS_FOR_BROKEN_FEED_CHECK && countTracked(current) * 2 < trips.size();
    }

    private long countTracked(Map<String, TripPrediction> current) {
        return trips.keySet().stream().filter(current::containsKey).count();
    }

    /** Forgets the trips being tracked, but not the stops they reached: those still mustn't count twice. */
    private void restart() {
        trips.clear();
        lastFeedTime = null;
        brokenFeedsInARow = 0;
    }

    /** The stop was reached between {@code from} and {@code to}, unless its prediction says otherwise. */
    private static Optional<DetectedArrival> reached(String tripId, TripState state, String stopId,
                                                     Instant predicted, Instant from, Instant to) {
        if (predicted == null || predicted.isAfter(to.plus(DUE_TOLERANCE))) {
            return Optional.empty(); // never had a prediction, or wasn't due yet: skipped, not reached
        }
        Instant arrivedAt = predicted.isBefore(from) ? from : predicted.isAfter(to) ? to : predicted;
        return Optional.of(new DetectedArrival(tripId, state.routeId, stopId, state.vehicleId, arrivedAt));
    }

    private static Instant feedTime(RealtimeFeed<?> feed) {
        return feed.timestamp() != null ? feed.timestamp() : Instant.now();
    }
}
