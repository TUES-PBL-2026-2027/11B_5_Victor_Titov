package tracker.collector.ingest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import tracker.collector.arrival.Arrival;
import tracker.collector.arrival.ArrivalRepository;
import tracker.collector.gtfs.realtime.GtfsRealtimeClient;
import tracker.collector.gtfs.realtime.RealtimeFeed;
import tracker.collector.gtfs.realtime.TripPrediction;
import tracker.collector.gtfs.realtime.VehiclePosition;
import tracker.collector.ingest.ArrivalDetector.DetectedArrival;
import tracker.collector.ingest.TimetableService.Snapshot;

/**
 * Polls the live feeds, detects arrivals, adds delay and vehicle, and stores them.
 *
 * <p>Arrivals can't be recovered from the feed later, so ones that fail to save (e.g. while the
 * database is down) wait in memory and are retried on every poll, up to
 * {@code collector.max-pending-arrivals}; past that the oldest are dropped.
 */
@Component
@ConditionalOnProperty(name = "collector.enabled", havingValue = "true")
public class ArrivalCollector {

    private static final Logger log = LoggerFactory.getLogger(ArrivalCollector.class);
    private static final Pattern VEHICLE_ID = Pattern.compile("[A-Za-z]*(\\d{1,5})");
    /** Share of live trips missing from the timetable above which the timetable is probably outdated. */
    private static final double UNKNOWN_TRIP_THRESHOLD = 0.2;

    private final GtfsRealtimeClient realtime;
    private final TimetableService timetable;
    private final ArrivalRepository arrivals;
    private final ArrivalDetector detector = new ArrivalDetector();
    private final Clock clock;
    private final int maxPending;

    /** Arrivals waiting to be saved. Only touched by the polling thread. */
    private final ArrayDeque<Arrival> pending = new ArrayDeque<>();

    // Counters for the 10-minute log summary (reset each time)
    private final AtomicLong polls = new AtomicLong();
    private final AtomicLong failedPolls = new AtomicLong();
    private final AtomicLong stored = new AtomicLong();
    private final AtomicLong withDelay = new AtomicLong();
    private final AtomicLong withVehicle = new AtomicLong();
    private final AtomicLong skipped = new AtomicLong();
    private final AtomicLong repeats = new AtomicLong();

    // Health state, read by CollectorHealthIndicator from another thread
    private final Instant startedAt;
    private volatile Instant lastSuccessfulPoll;
    private volatile Instant lastFeedTime;
    private volatile Instant lastArrivalStoredAt;
    private volatile int tripsUnderWay;
    private volatile int consecutiveFailedPolls;
    private volatile int pendingCount;
    private final AtomicLong storedTotal = new AtomicLong();
    private final AtomicLong withDelayTotal = new AtomicLong();
    private final AtomicLong withVehicleTotal = new AtomicLong();
    private final AtomicLong skippedTotal = new AtomicLong();
    private final AtomicLong repeatsTotal = new AtomicLong();
    private final AtomicLong droppedTotal = new AtomicLong();
    private final AtomicLong rejectedTotal = new AtomicLong();

    /**
     * What the collector has been doing, for the health check. Times are null until they first happen.
     *
     * @param pendingArrivals arrivals waiting to be saved because saving failed
     * @param droppedTotal    arrivals thrown away because too many were waiting
     * @param rejectedTotal   arrivals the database refused (bad data), thrown away
     * @param repeatsTotal    detections ignored because that trip had already reached that stop
     */
    public record Status(
            Instant startedAt,
            Instant lastSuccessfulPoll,
            Instant lastFeedTime,
            Instant lastArrivalStoredAt,
            int tripsUnderWay,
            int trackedTrips,
            int consecutiveFailedPolls,
            int pendingArrivals,
            long storedTotal,
            long withDelayTotal,
            long withVehicleTotal,
            long skippedTotal,
            long droppedTotal,
            long rejectedTotal,
            long repeatsTotal) {
    }

    public ArrivalCollector(GtfsRealtimeClient realtime, TimetableService timetable, ArrivalRepository arrivals,
                            CollectorProperties properties, Clock clock) {
        this.realtime = realtime;
        this.timetable = timetable;
        this.arrivals = arrivals;
        this.clock = clock;
        this.maxPending = properties.maxPendingArrivals();
        this.startedAt = clock.instant();
        log.info("Collecting arrivals every {}", properties.pollInterval());
    }

    @Scheduled(fixedDelayString = "${collector.poll-interval}")
    public void poll() {
        Snapshot snapshot = timetable.current().orElse(null);
        if (snapshot == null) return; // timetable still loading

        RealtimeFeed<TripPrediction> tripUpdates;
        try {
            tripUpdates = realtime.fetchTripUpdates();
        } catch (RuntimeException e) {
            failedPolls.incrementAndGet();
            consecutiveFailedPolls++;
            log.warn("Could not fetch trip updates: {}", e.toString());
            savePending(); // still retry what's waiting
            return;
        }
        polls.incrementAndGet();
        consecutiveFailedPolls = 0;
        lastSuccessfulPoll = clock.instant();
        lastFeedTime = tripUpdates.timestamp();
        tripsUnderWay = countTripsUnderWay(tripUpdates);
        if (!detector.isNew(tripUpdates)) {
            savePending(); // same feed as last poll: nothing to detect, so skip the vehicle download
            return;
        }
        checkTimetableIsCurrent(tripUpdates, snapshot);

        long repeatsBefore = detector.repeatsIgnored();
        List<DetectedArrival> detected = detector.process(tripUpdates, fetchVehicleByTrip());
        long newRepeats = detector.repeatsIgnored() - repeatsBefore;
        repeats.addAndGet(newRepeats);
        repeatsTotal.addAndGet(newRepeats);
        for (DetectedArrival d : detected) {
            Arrival arrival = toArrival(d, snapshot);
            if (arrival == null) {
                skipped.incrementAndGet();
                skippedTotal.incrementAndGet();
            } else {
                enqueue(arrival);
            }
        }
        savePending();
    }

    private void enqueue(Arrival arrival) {
        pending.addLast(arrival);
        if (pending.size() > maxPending) {
            pending.removeFirst();
            if (droppedTotal.incrementAndGet() % 1000 == 1) {
                log.warn("More than {} arrivals waiting to be saved; dropping the oldest ({} dropped so far)",
                        maxPending, droppedTotal.get());
            }
        }
        pendingCount = pending.size();
    }

    /**
     * Saves everything waiting. If the database is unreachable, all of it stays queued for the next poll.
     * If it rejects some rows as invalid, those would block the rest forever, so the batch is retried
     * row by row and only the rejected rows are dropped. Rows saved before a failure are skipped as
     * duplicates when retried.
     */
    private void savePending() {
        if (pending.isEmpty()) return;
        List<Arrival> batch = new ArrayList<>(pending);
        List<Arrival> rejected = new ArrayList<>();
        try {
            try {
                arrivals.saveAll(batch);
            } catch (DataIntegrityViolationException invalidRow) {
                for (Arrival a : batch) {
                    try {
                        arrivals.saveAll(List.of(a));
                    } catch (DataIntegrityViolationException e) {
                        rejected.add(a);
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("Could not save {} arrivals; keeping them to retry on the next poll: {}", batch.size(), e.toString());
            return;
        }
        pending.clear();
        pendingCount = 0;
        if (!rejected.isEmpty()) {
            rejectedTotal.addAndGet(rejected.size());
            log.warn("The database rejected {} arrivals, which were dropped; first: {}", rejected.size(), rejected.getFirst());
        }
        int saved = batch.size() - rejected.size();
        if (saved == 0) return;
        long delays = batch.stream().filter(a -> a.delaySeconds() != null && !rejected.contains(a)).count();
        long vehicles = batch.stream().filter(a -> a.vehicleNo() != null && !rejected.contains(a)).count();
        stored.addAndGet(saved);
        storedTotal.addAndGet(saved);
        withDelay.addAndGet(delays);
        withDelayTotal.addAndGet(delays);
        withVehicle.addAndGet(vehicles);
        withVehicleTotal.addAndGet(vehicles);
        lastArrivalStoredAt = clock.instant();
    }

    @Scheduled(initialDelay = 10, fixedRate = 10, timeUnit = TimeUnit.MINUTES)
    public void logSummary() {
        log.info("Last 10 min: {} arrivals stored ({} with delay, {} with vehicle), {} skipped, {} repeats ignored, "
                        + "{} waiting to be saved, {} polls, {} failed polls, tracking {} trips",
                stored.getAndSet(0), withDelay.getAndSet(0), withVehicle.getAndSet(0), skipped.getAndSet(0),
                repeats.getAndSet(0), pendingCount, polls.getAndSet(0), failedPolls.getAndSet(0), detector.trackedTrips());
    }

    public Status status() {
        return new Status(startedAt, lastSuccessfulPoll, lastFeedTime, lastArrivalStoredAt, tripsUnderWay,
                detector.trackedTrips(), consecutiveFailedPolls, pendingCount, storedTotal.get(),
                withDelayTotal.get(), withVehicleTotal.get(), skippedTotal.get(), droppedTotal.get(),
                rejectedTotal.get(), repeatsTotal.get());
    }

    /** Arrival row for a detected arrival, or null if its line or stop isn't collected (e.g. metro). */
    static Arrival toArrival(DetectedArrival d, Snapshot snapshot) {
        Short lineId = snapshot.lineIdByRoute().get(d.routeId());
        Short stopCode = snapshot.stopCodeByStopId().get(d.stopId());
        if (lineId == null || stopCode == null) return null;
        Short delay = snapshot.schedule().timetable().scheduledArrival(d.tripId(), d.stopId(), d.arrivedAt())
                .map(scheduled -> Duration.between(scheduled, d.arrivedAt()).toSeconds())
                .filter(s -> s >= Short.MIN_VALUE && s <= Short.MAX_VALUE)
                .map(Long::shortValue)
                .orElse(null);
        return new Arrival(lineId, stopCode, delay, vehicleNumber(d.vehicleId()),
                OffsetDateTime.ofInstant(d.arrivedAt(), ZoneOffset.UTC));
    }

    /** "A2013" -> 2013. The prefix (A, TB, TM) always matches the line's, so it isn't stored. */
    static Short vehicleNumber(String vehicleId) {
        if (vehicleId == null) return null;
        var m = VEHICLE_ID.matcher(vehicleId);
        if (!m.matches()) return null;
        int number = Integer.parseInt(m.group(1));
        return number <= Short.MAX_VALUE ? (short) number : null;
    }

    /** Trips whose next stop is due within 5 minutes: vehicles actually out on the road. */
    private static int countTripsUnderWay(RealtimeFeed<TripPrediction> feed) {
        Instant soon = (feed.timestamp() != null ? feed.timestamp() : Instant.now()).plus(Duration.ofMinutes(5));
        return (int) feed.entities().stream()
                .filter(t -> !t.stops().isEmpty() && !t.stops().getFirst().arrivalTime().isAfter(soon))
                .count();
    }

    private Map<String, String> fetchVehicleByTrip() {
        try {
            Map<String, String> byTrip = new HashMap<>();
            for (VehiclePosition v : realtime.fetchVehiclePositions().entities()) {
                if (!v.tripId().isEmpty() && !v.vehicleId().isEmpty()) byTrip.putIfAbsent(v.tripId(), v.vehicleId());
            }
            return byTrip;
        } catch (RuntimeException e) {
            log.warn("Could not fetch vehicle positions, storing arrivals without vehicle: {}", e.toString());
            return Map.of();
        }
    }

    private void checkTimetableIsCurrent(RealtimeFeed<TripPrediction> feed, Snapshot snapshot) {
        if (feed.entities().isEmpty()) return;
        long unknown = feed.entities().stream().filter(t -> !snapshot.schedule().timetable().hasTrip(t.tripId())).count();
        if (unknown > feed.entities().size() * UNKNOWN_TRIP_THRESHOLD) {
            log.warn("{} of {} live trips are not in the timetable; requesting a timetable refresh",
                    unknown, feed.entities().size());
            timetable.requestEarlyRefresh();
        }
    }
}
