package tracker.collector.ingest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.stereotype.Component;

import tracker.collector.ingest.TimetableService.Snapshot;

/**
 * Reports DOWN (HTTP 503 from /actuator/health) when collection has stopped working, even though
 * the app and database are fine: no timetable, the live feed unreachable or frozen, or vehicles on
 * the road but no arrivals being stored. Shown as "collector" in the health response.
 */
@Component
@ConditionalOnProperty(name = "collector.enabled", havingValue = "true")
public class CollectorHealthIndicator implements HealthIndicator {

    /** Time after startup to load the timetable and poll successfully before problems count. */
    static final Duration STARTUP_GRACE = Duration.ofMinutes(5);
    /** No successful trip-updates download for this long: the feed is unreachable or broken. */
    static final Duration POLL_STALE_AFTER = Duration.ofMinutes(2);
    /** The feed's own timestamp this old: the server stopped updating it. */
    static final Duration FEED_FROZEN_AFTER = Duration.ofMinutes(5);
    /** No arrivals stored for this long while the city is busy: detection or storage is broken. */
    static final Duration NO_ARRIVALS_AFTER = Duration.ofMinutes(10);
    /** Fewer trips under way than this (late night) and a lack of arrivals is normal. */
    static final int BUSY_TRIPS = 20;

    private final ArrivalCollector collector;
    private final TimetableService timetable;
    private final Clock clock;

    public CollectorHealthIndicator(ArrivalCollector collector, TimetableService timetable, Clock clock) {
        this.collector = collector;
        this.timetable = timetable;
        this.clock = clock;
    }

    @Override
    public Health health() {
        Instant now = clock.instant();
        ArrivalCollector.Status s = collector.status();
        Snapshot snapshot = timetable.current().orElse(null);
        boolean starting = Duration.between(s.startedAt(), now).compareTo(STARTUP_GRACE) < 0;

        String problem = problem(now, s, snapshot);
        Health.Builder health = problem == null ? Health.up()
                : starting ? Health.status(Status.UNKNOWN).withDetail("starting", problem)
                : Health.down().withDetail("problem", problem);
        return health.withDetails(details(s, snapshot)).build();
    }

    private static String problem(Instant now, ArrivalCollector.Status s, Snapshot snapshot) {
        if (snapshot == null) {
            return "No timetable loaded";
        }
        Instant lastPoll = s.lastSuccessfulPoll() != null ? s.lastSuccessfulPoll() : s.startedAt();
        if (Duration.between(lastPoll, now).compareTo(POLL_STALE_AFTER) > 0) {
            return "No successful poll of the live feed for " + minutes(lastPoll, now)
                    + " (" + s.consecutiveFailedPolls() + " failures in a row)";
        }
        if (s.lastFeedTime() != null && Duration.between(s.lastFeedTime(), now).compareTo(FEED_FROZEN_AFTER) > 0) {
            return "The live feed has not been updated for " + minutes(s.lastFeedTime(), now);
        }
        if (s.tripsUnderWay() >= BUSY_TRIPS) {
            Instant lastArrival = s.lastArrivalStoredAt() != null ? s.lastArrivalStoredAt() : s.startedAt();
            if (Duration.between(lastArrival, now).compareTo(NO_ARRIVALS_AFTER) > 0) {
                return s.tripsUnderWay() + " trips are under way but no arrivals were stored for "
                        + minutes(lastArrival, now);
            }
        }
        return null;
    }

    private static Map<String, Object> details(ArrivalCollector.Status s, Snapshot snapshot) {
        Map<String, Object> d = new LinkedHashMap<>();
        if (snapshot != null) {
            d.put("timetableVersion", snapshot.schedule().feedInfo() != null ? snapshot.schedule().feedInfo().version() : "?");
            d.put("timetableLoadedAt", snapshot.loadedAt().toString());
        }
        d.put("lastSuccessfulPoll", String.valueOf(s.lastSuccessfulPoll()));
        d.put("feedGeneratedAt", String.valueOf(s.lastFeedTime()));
        d.put("lastArrivalStoredAt", String.valueOf(s.lastArrivalStoredAt()));
        d.put("tripsUnderWay", s.tripsUnderWay());
        d.put("trackedTrips", s.trackedTrips());
        d.put("consecutiveFailedPolls", s.consecutiveFailedPolls());
        d.put("arrivalsStoredSinceStart", s.storedTotal());
        d.put("withDelayPercent", percent(s.withDelayTotal(), s.storedTotal()));
        d.put("withVehiclePercent", percent(s.withVehicleTotal(), s.storedTotal()));
        d.put("skippedSinceStart", s.skippedTotal());
        d.put("repeatsIgnoredSinceStart", s.repeatsTotal());
        d.put("arrivalsWaitingToBeSaved", s.pendingArrivals());
        d.put("droppedSinceStart", s.droppedTotal());
        d.put("rejectedByDatabaseSinceStart", s.rejectedTotal());
        return d;
    }

    private static String minutes(Instant from, Instant to) {
        return Duration.between(from, to).toMinutes() + " min";
    }

    private static double percent(long part, long total) {
        return total == 0 ? 0 : Math.round(1000.0 * part / total) / 10.0;
    }
}
