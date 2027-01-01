package tracker.collector.weather;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Saves Sofia's hourly weather next to the arrivals, so delays can be compared with rain and snow.
 * Each run fills in every hour since the last stored one (or since the first arrival, when the table
 * is empty), so hours missed while the app was down are filled in too. Future hours are not saved.
 */
@Component
@ConditionalOnProperty(name = {"collector.enabled", "weather.enabled"}, havingValue = "true")
public class WeatherCollector {

    private static final Logger log = LoggerFactory.getLogger(WeatherCollector.class);
    /** Open-Meteo's forecast API serves about 3 months back; asking for more is refused. */
    static final int MAX_DAYS_BACK = 90;
    /** Re-fetch the last day: Open-Meteo revises the newest hours as more measurements come in. */
    static final Duration REVISED_PERIOD = Duration.ofDays(1);

    private final OpenMeteoClient client;
    private final WeatherRepository weather;
    private final Clock clock;

    public WeatherCollector(OpenMeteoClient client, WeatherRepository weather, Clock clock) {
        this.client = client;
        this.weather = weather;
        this.clock = clock;
    }

    @Scheduled(initialDelayString = "30s", fixedDelayString = "${weather.refresh-interval}")
    public void update() {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        try {
            LocalDate from = startDate(weather.latestObservedAt(), weather.firstArrivalAt(), today);
            List<WeatherReading> past = client.fetchHourly(from, today).stream()
                    .filter(r -> !r.observedAt().isAfter(now))
                    .toList();
            weather.upsert(past);
            if (past.isEmpty()) {
                log.warn("Open-Meteo sent no weather for {} to {}", from, today);
                return;
            }
            WeatherReading last = past.getLast();
            log.info("Saved {} hours of weather since {}; at {}: {} °C, {} cm of snow on the ground, weather code {}",
                    past.size(), from, last.observedAt(), last.temperatureC(), last.snowDepthCm(), last.weatherCode());
        } catch (RuntimeException e) {
            log.warn("Could not fetch or save the weather, will try again at the next update: {}", e.toString());
        }
    }

    /** The first UTC day to fetch: shortly before the newest stored hour, else the first arrival's day. */
    static LocalDate startDate(Optional<Instant> latestWeather, Optional<Instant> firstArrival, LocalDate today) {
        LocalDate from = latestWeather.map(t -> t.minus(REVISED_PERIOD))
                .or(() -> firstArrival)
                .map(t -> LocalDate.ofInstant(t, ZoneOffset.UTC))
                .orElse(today);
        LocalDate oldestAvailable = today.minusDays(MAX_DAYS_BACK);
        return from.isBefore(oldestAvailable) ? oldestAvailable : from;
    }
}
