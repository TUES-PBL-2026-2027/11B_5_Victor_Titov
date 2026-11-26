package tracker.collector.gtfs;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings under {@code gtfs.*} in application.yaml. */
@ConfigurationProperties("gtfs")
public record GtfsProperties(
        String baseUrl,
        Duration connectTimeout,
        Duration readTimeout) {
}
