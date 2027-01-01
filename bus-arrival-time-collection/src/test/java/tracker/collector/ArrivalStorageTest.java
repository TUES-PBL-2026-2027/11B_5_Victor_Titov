package tracker.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.ZoneId;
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
import tracker.collector.arrival.ArrivalPage;
import tracker.collector.arrival.ArrivalQuery;
import tracker.collector.arrival.ArrivalRepository;
import tracker.collector.arrival.RecordedArrival;
import tracker.collector.serviceday.DayType;
import tracker.collector.serviceday.ServiceDayRepository;
import tracker.collector.serviceday.ServiceDayRepository.ServiceDay;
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
    @Autowired ServiceDayRepository serviceDays;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE arrival, line, weather, service_day RESTART IDENTITY CASCADE").update();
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

        List<Arrival> history = lineHistory(line94, now.minusDays(5), now.plusSeconds(1));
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
        assertThat(lineHistory(line, t.minusMinutes(1), t.plusMinutes(1)))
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

    /** Every arrival of a line in [from, to), following the pages. */
    private List<Arrival> lineHistory(short line, OffsetDateTime from, OffsetDateTime to) {
        return all(new ArrivalQuery(line, null, from, to, null, null, 1000)).stream()
                .map(r -> new Arrival(r.lineId(), r.stopCode(), r.delaySeconds(), r.vehicleNo(), r.arrivedAt()))
                .toList();
    }

    private List<RecordedArrival> all(ArrivalQuery query) {
        List<RecordedArrival> result = new ArrayList<>();
        for (ArrivalQuery q = query; q != null; ) {
            ArrivalPage page = arrivals.findPage(q);
            result.addAll(page.arrivals());
            q = page.nextFrom() == null ? null : q.startingAt(page.nextFrom());
        }
        return result;
    }

    private static OffsetDateTime sofia(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(ZoneId.of("Europe/Sofia")).toOffsetDateTime();
    }

    @Test
    void serviceDaysKeepThePastAndFollowTheTimetableFromToday() {
        LocalDate today = LocalDate.parse("2026-12-02");
        serviceDays.save(Map.of(LocalDate.parse("2026-12-01"), DayType.WEEKDAY, today, DayType.WEEKDAY,
                LocalDate.parse("2027-07-02"), DayType.WEEKDAY), today, MonthDay.of(7, 1), MonthDay.of(8, 31));
        // a new timetable says otherwise about all three days, and the summer period changes
        serviceDays.save(Map.of(LocalDate.parse("2026-12-01"), DayType.WEEKEND, today, DayType.WEEKEND,
                LocalDate.parse("2027-07-02"), DayType.WEEKEND), today, MonthDay.of(7, 5), MonthDay.of(9, 14));

        assertThat(serviceDays.findAll()).containsExactly(
                new ServiceDay(LocalDate.parse("2026-12-01"), DayType.WEEKDAY, false), // past: kept
                new ServiceDay(today, DayType.WEEKEND, false),
                new ServiceDay(LocalDate.parse("2027-07-02"), DayType.WEEKEND, false)); // before 07-05 now
        serviceDays.save(Map.of(), today, MonthDay.of(7, 1), MonthDay.of(8, 31));
        assertThat(serviceDays.findAll()).extracting(ServiceDay::summer).containsExactly(false, false, true);
    }

    @Test
    void historyFiltersByTheTimetableOfTheServiceDay() {
        Map<String, Short> ids = lines.sync(List.of(new LineDefinition("A200", TransportType.BUS, "314"),
                new LineDefinition("A4", TransportType.BUS, "11")));
        short l314 = ids.get("A200"), l11 = ids.get("A4");
        // Fri 4 Dec 2026 weekday, Sat 5 Dec weekend, Thu 1 Jul 2027 a summer weekday
        serviceDays.save(Map.of(LocalDate.parse("2026-12-04"), DayType.WEEKDAY, LocalDate.parse("2026-12-05"), DayType.WEEKEND,
                LocalDate.parse("2027-07-01"), DayType.WEEKDAY), LocalDate.parse("2026-12-01"), MonthDay.of(7, 1), MonthDay.of(8, 31));
        arrivals.saveAll(List.of(
                new Arrival(l314, (short) 6264, (short) 60, (short) 3600, sofia("2026-12-04T10:16:30")),
                new Arrival(l314, (short) 6264, (short) 90, (short) 3601, sofia("2026-12-05T00:40:00")), // Friday night: Friday's service
                new Arrival(l314, (short) 6264, (short) 30, (short) 3602, sofia("2026-12-05T10:16:30")),
                new Arrival(l314, (short) 1512, (short) 0, (short) 3602, sofia("2026-12-05T10:07:00")),
                new Arrival(l11, (short) 6264, null, null, sofia("2026-12-05T11:00:00")),
                new Arrival(l314, (short) 6264, (short) 10, (short) 3603, sofia("2027-07-01T08:00:00"))));

        var weekdays = all(new ArrivalQuery(l314, null, null, null, DayType.WEEKDAY, null, 100));
        assertThat(weekdays).extracting(RecordedArrival::vehicleNo).containsExactly((short) 3600, (short) 3601, (short) 3603);
        assertThat(weekdays).extracting(RecordedArrival::summer).containsExactly(false, false, true);

        assertThat(all(new ArrivalQuery(l314, null, null, null, DayType.WEEKDAY, false, 100)))
                .extracting(RecordedArrival::vehicleNo).containsExactly((short) 3600, (short) 3601);
        assertThat(all(new ArrivalQuery(l314, null, null, null, null, true, 100)))
                .singleElement().satisfies(a -> assertThat(a.dayType()).isEqualTo(DayType.WEEKDAY));

        // a stop's history covers every line; the weekend there: line 314 and line 11
        var weekendAtStop = all(new ArrivalQuery(null, (short) 6264, null, null, DayType.WEEKEND, null, 100));
        assertThat(weekendAtStop).extracting(RecordedArrival::lineId).containsExactly(l314, l11);
        assertThat(weekendAtStop.get(1).delaySeconds()).isNull();
        assertThat(all(new ArrivalQuery(l11, (short) 6264, null, null, null, null, 100))).hasSize(1);
    }

    @Test
    void pagesNeverSplitArrivalsWithTheSameTime() {
        short line = lines.sync(List.of(new LineDefinition("A200", TransportType.BUS, "314"))).get("A200");
        OffsetDateTime t = OffsetDateTime.parse("2026-12-02T08:00:00Z");
        List<Arrival> stored = new ArrayList<>();
        for (int poll = 0; poll < 10; poll++) {        // 10 polls, 15 s apart, each storing 3 arrivals at once
            for (int stop = 1; stop <= 3; stop++) {
                stored.add(new Arrival(line, (short) stop, (short) 0, (short) 3600, t.plusSeconds(15L * poll)));
            }
        }
        arrivals.saveAll(stored);

        ArrivalPage first = arrivals.findPage(new ArrivalQuery(line, null, null, null, null, null, 7));
        assertThat(first.arrivals()).hasSize(6);       // 7 would split the third poll
        assertThat(first.nextFrom()).isEqualTo(t.plusSeconds(30));
        assertThat(all(new ArrivalQuery(line, null, null, null, null, null, 7))).hasSize(30);

        // a limit smaller than one poll still returns every arrival, a poll at a time
        ArrivalPage tiny = arrivals.findPage(new ArrivalQuery(line, null, null, null, null, null, 2));
        assertThat(tiny.arrivals()).hasSize(3);
        assertThat(all(new ArrivalQuery(line, null, null, null, null, null, 2))).hasSize(30);
        assertThat(all(new ArrivalQuery(line, null, t, t.plusSeconds(45), null, null, 2))).hasSize(9);
    }
}
