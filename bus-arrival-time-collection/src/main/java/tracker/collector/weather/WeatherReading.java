package tracker.collector.weather;

import java.time.Instant;

/**
 * One hour of weather; any value can be missing (null).
 *
 * @param observedAt      end of the hour
 * @param temperatureC    at observedAt
 * @param precipitationMm rain and melted snow during the hour before observedAt
 * @param snowfallCm      fresh snow during the hour before observedAt
 * @param snowDepthCm     snow on the ground at observedAt
 * @param weatherCode     WMO weather code (61 rain, 73 moderate snow, ...)
 */
public record WeatherReading(
        Instant observedAt,
        Double temperatureC,
        Double precipitationMm,
        Double snowfallCm,
        Short snowDepthCm,
        Short weatherCode) {
}
