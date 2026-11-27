package tracker.collector.ingest;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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

/** Polls the live feeds, detects arrivals, adds delay and vehicle, and stores them. */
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

    private final AtomicLong polls = new AtomicLong();
    private final AtomicLong failedPolls = new AtomicLong();
    private final AtomicLong stored = new AtomicLong();
    private final AtomicLong withDelay = new AtomicLong();
    private final AtomicLong withVehicle = new AtomicLong();
    private final AtomicLong skipped = new AtomicLong();

    public ArrivalCollector(GtfsRealtimeClient realtime, TimetableService timetable, ArrivalRepository arrivals,
                            CollectorProperties properties) {
        this.realtime = realtime;
        this.timetable = timetable;
        this.arrivals = arrivals;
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
            log.warn("Could not fetch trip updates: {}", e.toString());
            return;
        }
        polls.incrementAndGet();
        checkTimetableIsCurrent(tripUpdates, snapshot);

        List<DetectedArrival> detected = detector.process(tripUpdates, fetchVehicleByTrip());
        List<Arrival> rows = new ArrayList<>(detected.size());
        for (DetectedArrival d : detected) {
            Arrival arrival = toArrival(d, snapshot);
            if (arrival == null) {
                skipped.incrementAndGet();
                continue;
            }
            rows.add(arrival);
            if (arrival.delaySeconds() != null) withDelay.incrementAndGet();
            if (arrival.vehicleNo() != null) withVehicle.incrementAndGet();
        }
        arrivals.saveAll(rows);
        stored.addAndGet(rows.size());
    }

    @Scheduled(initialDelay = 10, fixedRate = 10, timeUnit = TimeUnit.MINUTES)
    public void logSummary() {
        long n = stored.getAndSet(0);
        log.info("Last 10 min: {} arrivals stored ({} with delay, {} with vehicle), {} skipped, {} polls, {} failed polls, tracking {} trips",
                n, withDelay.getAndSet(0), withVehicle.getAndSet(0), skipped.getAndSet(0),
                polls.getAndSet(0), failedPolls.getAndSet(0), detector.trackedTrips());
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
