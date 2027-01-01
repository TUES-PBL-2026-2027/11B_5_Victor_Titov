package tracker.backend.timetable;

import java.time.Duration;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code timetable.*} in application.yaml.
 *
 * @param electricBusRoutes route ids filed as trolleybus that run electric buses
 */
@ConfigurationProperties("timetable")
public record TimetableProperties(boolean enabled, Duration refreshInterval, Set<String> electricBusRoutes) {

    public TimetableProperties {
        electricBusRoutes = electricBusRoutes == null ? Set.of() : Set.copyOf(electricBusRoutes);
    }
}
