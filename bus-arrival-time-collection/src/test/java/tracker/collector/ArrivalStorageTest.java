package tracker.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import tracker.collector.arrival.Arrival;
import tracker.collector.arrival.ArrivalRepository;
import tracker.collector.line.LineRepository;
import tracker.collector.line.LineRepository.LineDefinition;
import tracker.collector.line.TransportType;
import tracker.collector.stop.StopRepository;
import tracker.collector.weather.WeatherReading;
import tracker.collector.weather.WeatherRepository;

/** Runs against a real TimescaleDB in Docker, with the Flyway migrations applied. */
@SpringBootTest(properties = "collector.enabled=false") // no live polling during tests
@Testcontainers
class ArrivalStorageTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer db = new PostgreSQLContainer(
            DockerImageName.parse("timescale/timescaledb:2.32.1-pg18").asCompatibleSubstituteFor("postgres"));

    @Autowired LineRepository lines;
    @Autowired StopRepository stops;
    @Autowired ArrivalRepository arrivals;
    @Autowired WeatherRepository weather;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE arrival, line, weather RESTART IDENTITY CASCADE").update();
    }

    @Test
    void lineSyncKeepsIdsUpdatesNamesAndDoesNotWasteIds() {
        Map<String, Short> first = lines.sync(List.of(
                new LineDefinition("A4", TransportType.BUS, "11"),
                new LineDefinition("TB2", TransportType.TROLLEYBUS, "11"),
                new LineDefinition("TM29", TransportType.TRAM, "11")));
        assertThat(first.values()).containsExactlyInAnyOrder((short) 1, (short) 2, (short) 3);

        // re-sync many times with a renamed line and an electric-bus override
        Map<String, Short> again = null;
        for (int i = 0; i < 5; i++) {
            again = lines.sync(List.of(
                    new LineDefinition("A4", TransportType.BUS, "11"),
                    new LineDefinition("TB2", TransportType.BUS, "11E"),
                    new LineDefinition("TM29", TransportType.TRAM, "11")));
        }
        assertThat(again).isEqualTo(first);
        assertThat(lines.findAll()).filteredOn(l -> l.routeId().equals("TB2"))
                .singleElement().satisfies(l -> {
                    assertThat(l.name()).isEqualTo("11E");
                    assertThat(l.transportType()).isEqualTo(TransportType.BUS);
                });
        // a new route gets the next id: the repeated syncs didn't use any up
        assertThat(lines.sync(List.of(new LineDefinition("A94", TransportType.BUS, "94"))))
                .containsEntry("A94", (short) 4);
    }

    @Test
    void stopUpsertAddsAndRenames() {
        stops.upsert(Map.of((short) 328, "БУЛ. К. ВЕЛИЧКОВ", (short) 12, "А"));
        stops.upsert(Map.of((short) 12, "Б"));
        assertThat(jdbc.sql("SELECT name FROM stop WHERE code = 12").query(String.class).single()).isEqualTo("Б");
        assertThat(jdbc.sql("SELECT count(*) FROM stop").query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void lineHistoryWithDelayAndVehicleWorksAcrossCompressedAndRecentChunks() {
        Map<String, Short> ids = lines.sync(List.of(
                new LineDefinition("A94", TransportType.BUS, "94"),
                new LineDefinition("A280", TransportType.BUS, "280")));
        short line94 = ids.get("A94"), line280 = ids.get("A280");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).withNano(0);

        // 5 days of arrivals for two lines, one per hour per line; every 3rd without delay/vehicle
        List<Arrival> all = new ArrayList<>();
        for (int h = 0; h < 5 * 24; h++) {
            Short delay = h % 3 == 0 ? null : (short) (h * 7 - 100);
            Short vehicle = h % 3 == 0 ? null : (short) (2000 + h % 4);
            all.add(new Arrival(line94, (short) 12, delay, vehicle, now.minusHours(h)));
            all.add(new Arrival(line280, (short) 2193, (short) 60, (short) 7189, now.minusHours(h)));
        }
        arrivals.saveAll(all);

        // Compress everything older than 2 days, as the background policy would
        int compressed = jdbc.sql("SELECT count(compress_chunk(c)) FROM show_chunks('arrival', older_than => INTERVAL '2 days') c")
                .query(Integer.class).single();
        assertThat(compressed).isPositive();

        // Re-inserting existing arrivals (including ones in compressed chunks) is skipped
        arrivals.saveAll(all);

        List<Arrival> history = arrivals.findByLine(line94, now.minusDays(5), now.plusSeconds(1));
        List<Arrival> expected = all.stream().filter(a -> a.lineId() == line94)
                .sorted((a, b) -> a.arrivedAt().compareTo(b.arrivedAt())).toList();
        assertThat(history).hasSize(5 * 24)
                .usingRecursiveFieldByFieldElementComparatorIgnoringFields("arrivedAt")
                .containsExactlyElementsOf(expected);
        assertThat(history).extracting(a -> a.arrivedAt().toInstant())
                .containsExactlyElementsOf(expected.stream().map(a -> a.arrivedAt().toInstant()).toList());
    }

    /** The collector relies on invalid rows being reported as DataIntegrityViolationException, even in a batch. */
    @Test
    void invalidRowsAreReportedAsDataIntegrityViolations() {
        short line = lines.sync(List.of(new LineDefinition("A94", TransportType.BUS, "94"))).get("A94");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Arrival valid = new Arrival(line, (short) 12, null, null, now);
        Arrival unknownLine = new Arrival((short) 999, (short) 12, null, null, now);
        assertThatThrownBy(() -> arrivals.saveAll(List.of(valid, unknownLine)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void twoVehiclesAtTheSameStopAndTimeAreBothKept() {
        short line = lines.sync(List.of(new LineDefinition("TM29", TransportType.TRAM, "11"))).get("TM29");
        OffsetDateTime t = OffsetDateTime.now(ZoneOffset.UTC).withNano(0);
        arrivals.saveAll(List.of(
                new Arrival(line, (short) 891, (short) 60, (short) 508, t),
                new Arrival(line, (short) 891, (short) 200, (short) 509, t),   // bunched tram right behind
                new Arrival(line, (short) 891, null, null, t),
                new Arrival(line, (short) 891, null, null, t)));               // retried copy without vehicle
        assertThat(arrivals.findByLine(line, t.minusMinutes(1), t.plusMinutes(1)))
                .extracting(Arrival::vehicleNo).containsExactlyInAnyOrder((short) 508, (short) 509, null);
    }

    @Test
    void weatherIsSavedAndRevisedHoursAreOverwritten() {
        Instant h1 = Instant.parse("2026-11-29T07:00:00Z"), h2 = Instant.parse("2026-11-29T08:00:00Z");
        assertThat(weather.latestObservedAt()).isEmpty();

        weather.upsert(List.of(
                new WeatherReading(h1, -4.7, 1.0, 0.7, (short) 12, (short) 73),
                new WeatherReading(h2, null, null, null, null, null)));
        weather.upsert(List.of(new WeatherReading(h2, -5.0, 0.9, 0.63, (short) 13, (short) 75))); // revised

        assertThat(weather.findAll()).containsExactly(
                new WeatherReading(h1, -4.7, 1.0, 0.7, (short) 12, (short) 73),
                new WeatherReading(h2, -5.0, 0.9, 0.6, (short) 13, (short) 75)); // stored to 0.1 cm
        assertThat(weather.latestObservedAt()).contains(h2);
    }

    @Test
    void firstArrivalTimeIsWhereTheWeatherStarts() {
        assertThat(weather.firstArrivalAt()).isEmpty();
        short line = lines.sync(List.of(new LineDefinition("A94", TransportType.BUS, "94"))).get("A94");
        OffsetDateTime first = OffsetDateTime.parse("2026-11-28T13:56:12Z");
        arrivals.saveAll(List.of(new Arrival(line, (short) 12, null, null, first.plusHours(3)),
                new Arrival(line, (short) 12, null, null, first)));
        assertThat(weather.firstArrivalAt()).contains(first.toInstant());
    }
}
