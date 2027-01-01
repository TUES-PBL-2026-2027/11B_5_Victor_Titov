package tracker.collector.gtfs;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code gtfs.*} in application.yaml.
 *
 * @param readTimeout       limit for the ~1 MB live feeds
 * @param staticReadTimeout limit for downloading the ~20 MB timetable, which can be slow on a weak link
 */
@ConfigurationProperties("gtfs")
public record GtfsProperties(
        String baseUrl,
        Duration connectTimeout,
        Duration readTimeout,
        Duration staticReadTimeout) {

    public GtfsProperties {
        if (staticReadTimeout == null) staticReadTimeout = Duration.ofMinutes(5);
    }
}
