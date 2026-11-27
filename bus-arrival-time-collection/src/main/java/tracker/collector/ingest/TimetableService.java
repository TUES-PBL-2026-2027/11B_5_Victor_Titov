package tracker.collector.ingest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import tracker.collector.gtfs.schedule.GtfsRoute;
import tracker.collector.gtfs.schedule.GtfsSchedule;
import tracker.collector.gtfs.schedule.GtfsScheduleClient;
import tracker.collector.gtfs.schedule.GtfsStop;
import tracker.collector.line.LineRepository;
import tracker.collector.line.LineRepository.LineDefinition;
import tracker.collector.line.TransportType;
import tracker.collector.stop.StopRepository;

/**
 * Keeps the current timetable in memory and the line and stop tables in sync with it.
 * Loads at startup, then re-downloads every {@code collector.timetable-refresh-interval}
 * (the server doesn't say when it changed), or sooner if the collector sees unknown trips.
 */
@Component
@ConditionalOnProperty(name = "collector.enabled", havingValue = "true")
public class TimetableService {

    private static final Logger log = LoggerFactory.getLogger(TimetableService.class);
    private static final Pattern STOP_CODE = Pattern.compile("\\d{4}");
    private static final Duration MIN_TIME_BETWEEN_EARLY_REFRESHES = Duration.ofMinutes(15);

    /** A loaded timetable plus the database ids it maps to. */
    public record Snapshot(
            GtfsSchedule schedule,
            Map<String, Short> lineIdByRoute,
            Map<String, Short> stopCodeByStopId,
            Instant loadedAt) {
    }

    private final GtfsScheduleClient scheduleClient;
    private final LineRepository lines;
    private final StopRepository stops;
    private final CollectorProperties properties;
    private final Clock clock;
    private final AtomicReference<Snapshot> current = new AtomicReference<>();
    private volatile boolean earlyRefreshRequested;

    public TimetableService(GtfsScheduleClient scheduleClient, LineRepository lines, StopRepository stops,
                            CollectorProperties properties, Clock clock) {
        this.scheduleClient = scheduleClient;
        this.lines = lines;
        this.stops = stops;
        this.properties = properties;
        this.clock = clock;
    }

    public Optional<Snapshot> current() {
        return Optional.ofNullable(current.get());
    }

    /** Ask for a reload soon, e.g. because the live feed refers to trips this timetable doesn't have. */
    public void requestEarlyRefresh() {
        earlyRefreshRequested = true;
    }

    /** Checked every 5 minutes; retries every 5 minutes while no timetable could be loaded. */
    @Scheduled(initialDelay = 0, fixedDelay = 5, timeUnit = TimeUnit.MINUTES)
    public void refreshIfDue() {
        Snapshot snapshot = current.get();
        Duration age = snapshot == null ? null : Duration.between(snapshot.loadedAt(), clock.instant());
        boolean due = snapshot == null
                || age.compareTo(properties.timetableRefreshInterval()) >= 0
                || earlyRefreshRequested && age.compareTo(MIN_TIME_BETWEEN_EARLY_REFRESHES) >= 0;
        if (!due) return;
        try {
            current.set(load());
            earlyRefreshRequested = false;
        } catch (RuntimeException e) {
            log.warn("Could not load the timetable, will retry in 5 minutes: {}", e.toString());
        }
    }

    Snapshot load() {
        long start = System.nanoTime();
        GtfsSchedule schedule = scheduleClient.fetch();

        List<LineDefinition> definitions = new ArrayList<>();
        TreeSet<String> electricBusLines = new TreeSet<>();
        for (GtfsRoute route : schedule.routes()) {
            TransportType type = transportType(route);
            if (type == null) continue; // metro: not collected
            if (route.routeType() == GtfsRoute.TROLLEYBUS && type == TransportType.BUS) {
                electricBusLines.add(route.shortName());
            }
            definitions.add(new LineDefinition(route.routeId(), type, route.shortName()));
        }
        Map<String, Short> lineIds = lines.sync(definitions);

        // Bus, tram and trolleybus stops have 4-digit codes; metro platforms have short ones and are skipped.
        // One code is shared by the stop's bus, tram and trolleybus platforms (A0328, TB0328).
        Map<String, Short> stopCodes = new HashMap<>();
        Map<Short, String> stopNames = new TreeMap<>();
        for (GtfsStop stop : schedule.stops()) {
            if (stop.locationType() != 0 || !STOP_CODE.matcher(stop.code()).matches()) continue;
            short code = Short.parseShort(stop.code());
            stopCodes.put(stop.stopId(), code);
            stopNames.putIfAbsent(code, stop.name());
        }
        stops.upsert(stopNames);

        var unknownOverrides = new TreeSet<>(properties.electricBusRoutes());
        schedule.routes().forEach(r -> unknownOverrides.remove(r.routeId()));
        if (!unknownOverrides.isEmpty()) {
            log.warn("collector.electric-bus-routes has route ids not in the timetable: {}", unknownOverrides);
        }
        log.info("Loaded timetable version {} in {} ms: {} trips, {} lines (stored as buses: {}), {} stops",
                schedule.feedInfo() != null ? schedule.feedInfo().version() : "?",
                (System.nanoTime() - start) / 1_000_000, schedule.timetable().tripCount(),
                lineIds.size(), electricBusLines, stopNames.size());
        return new Snapshot(schedule, lineIds, Map.copyOf(stopCodes), clock.instant());
    }

    TransportType transportType(GtfsRoute route) {
        return switch (route.routeType()) {
            case GtfsRoute.TRAM -> TransportType.TRAM;
            case GtfsRoute.BUS -> TransportType.BUS;
            case GtfsRoute.TROLLEYBUS -> properties.electricBusRoutes().contains(route.routeId())
                    ? TransportType.BUS : TransportType.TROLLEYBUS;
            default -> null; // metro and anything unexpected
        };
    }
}
