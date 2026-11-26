package tracker.collector.transitapi;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings under {@code transit-api.*} in application.yaml. */
@ConfigurationProperties("transit-api")
public record TransitApiProperties(
        String baseUrl,
        List<String> stopCodes,
        Duration pollInterval) {
}
