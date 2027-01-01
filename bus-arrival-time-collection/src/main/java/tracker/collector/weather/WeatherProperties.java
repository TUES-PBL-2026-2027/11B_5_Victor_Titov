package tracker.collector.weather;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code weather.*} in application.yaml.
 *
 * @param latitude        where in Sofia the weather is taken for (the city centre)
 * @param refreshInterval how often to fetch; Open-Meteo has hourly values
 */
@ConfigurationProperties("weather")
public record WeatherProperties(
        boolean enabled,
        String baseUrl,
        double latitude,
        double longitude,
        Duration refreshInterval,
        Duration connectTimeout,
        Duration readTimeout) {

    public WeatherProperties {
        if (connectTimeout == null) connectTimeout = Duration.ofSeconds(10);
        if (readTimeout == null) readTimeout = Duration.ofSeconds(30);
    }
}
