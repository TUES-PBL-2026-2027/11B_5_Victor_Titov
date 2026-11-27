package tracker.collector.ingest;

import java.time.Duration;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code collector.*} in application.yaml.
 *
 * @param electricBusRoutes  route ids the feed files as trolleybus but which run electric buses;
 *                           they are stored as {@code BUS}
 * @param maxPendingArrivals how many unsaved arrivals to keep for retrying while the database is down
 */
@ConfigurationProperties("collector")
public record CollectorProperties(
        boolean enabled,
        Duration pollInterval,
        Duration timetableRefreshInterval,
        Set<String> electricBusRoutes,
        int maxPendingArrivals) {

    public CollectorProperties {
        electricBusRoutes = electricBusRoutes == null ? Set.of() : Set.copyOf(electricBusRoutes);
        if (maxPendingArrivals <= 0) maxPendingArrivals = 100_000;
    }
}
