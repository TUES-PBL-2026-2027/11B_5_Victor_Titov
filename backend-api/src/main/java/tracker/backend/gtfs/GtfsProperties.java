package tracker.backend.gtfs;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code gtfs.*} in application.yaml.
 *
 * @param liveReadTimeout   limit for the whole download of a live feed
 * @param staticReadTimeout limit for the whole download of the ~20 MB timetable
 */
@ConfigurationProperties("gtfs")
public record GtfsProperties(String baseUrl, Duration connectTimeout, Duration liveReadTimeout, Duration staticReadTimeout) {
}
