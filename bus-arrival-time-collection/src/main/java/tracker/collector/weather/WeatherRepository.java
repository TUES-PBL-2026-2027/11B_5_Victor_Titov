package tracker.collector.weather;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class WeatherRepository {

    private final JdbcTemplate jdbc;

    public WeatherRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Adds new hours and overwrites hours already stored, since Open-Meteo revises the most recent ones. */
    public void upsert(List<WeatherReading> readings) {
        if (readings.isEmpty()) return;
        jdbc.batchUpdate("""
                        INSERT INTO weather (observed_at, temperature_c, precipitation_mm, snowfall_cm, snow_depth_cm, weather_code)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (observed_at) DO UPDATE SET
                            temperature_c = EXCLUDED.temperature_c, precipitation_mm = EXCLUDED.precipitation_mm,
                            snowfall_cm = EXCLUDED.snowfall_cm, snow_depth_cm = EXCLUDED.snow_depth_cm,
                            weather_code = EXCLUDED.weather_code""",
                readings, 500, (ps, r) -> {
                    ps.setObject(1, OffsetDateTime.ofInstant(r.observedAt(), ZoneOffset.UTC));
                    ps.setObject(2, r.temperatureC(), Types.NUMERIC);
                    ps.setObject(3, r.precipitationMm(), Types.NUMERIC);
                    ps.setObject(4, r.snowfallCm(), Types.NUMERIC);
                    ps.setObject(5, r.snowDepthCm(), Types.SMALLINT);
                    ps.setObject(6, r.weatherCode(), Types.SMALLINT);
                });
    }

    /** The newest stored hour, if any. */
    public Optional<Instant> latestObservedAt() {
        return Optional.ofNullable(jdbc.queryForObject("SELECT max(observed_at) FROM weather", OffsetDateTime.class))
                .map(OffsetDateTime::toInstant);
    }

    /** When the first arrival was stored, if any: weather is filled in from there on. */
    public Optional<Instant> firstArrivalAt() {
        return Optional.ofNullable(jdbc.queryForObject("SELECT min(arrived_at) FROM arrival", OffsetDateTime.class))
                .map(OffsetDateTime::toInstant);
    }

    public List<WeatherReading> findAll() {
        return jdbc.query("""
                        SELECT observed_at, temperature_c, precipitation_mm, snowfall_cm, snow_depth_cm, weather_code
                        FROM weather ORDER BY observed_at""",
                (rs, n) -> new WeatherReading(
                        rs.getObject("observed_at", OffsetDateTime.class).toInstant(),
                        decimal(rs, "temperature_c"),
                        decimal(rs, "precipitation_mm"),
                        decimal(rs, "snowfall_cm"),
                        rs.getObject("snow_depth_cm", Short.class),
                        rs.getObject("weather_code", Short.class)));
    }

    private static Double decimal(ResultSet rs, String column) throws SQLException {
        BigDecimal value = rs.getBigDecimal(column);
        return value == null ? null : value.doubleValue();
    }
}
