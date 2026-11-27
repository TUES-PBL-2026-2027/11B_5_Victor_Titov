package tracker.collector.ingest;

import java.time.Duration;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code collector.*} in application.yaml.
 *
 * @param electricBusRoutes route ids the feed files as trolleybus but which run electric buses;
 *                          they are stored as {@code BUS}
 */
@ConfigurationProperties("collector")
public record CollectorProperties(
        boolean enabled,
        Duration pollInterval,
        Duration timetableRefreshInterval,
        Set<String> electricBusRoutes) {

    public CollectorProperties {
        electricBusRoutes = electricBusRoutes == null ? Set.of() : Set.copyOf(electricBusRoutes);
    }
}
