package tracker.collector.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import tracker.collector.TestClock;
import tracker.collector.gtfs.GtfsFeedException;
import tracker.collector.gtfs.schedule.GtfsRoute;
import tracker.collector.gtfs.schedule.GtfsSchedule;
import tracker.collector.gtfs.schedule.GtfsScheduleClient;
import tracker.collector.gtfs.schedule.TestGtfsZip;
import tracker.collector.line.LineRepository;
import tracker.collector.line.LineRepository.LineDefinition;
import tracker.collector.line.TransportType;
import tracker.collector.serviceday.DayType;
import tracker.collector.serviceday.ServiceDayRepository;
import tracker.collector.stop.StopRepository;

class TimetableServiceTest {

    private static final GtfsSchedule SCHEDULE = TestGtfsZip.sofia()
            .file("routes.txt", "route_id,route_short_name,route_long_name,route_type\n"
                    + "A4,11,,3\nTB2,11,,11\nTM29,11,,0\nTB39,73,,11\nM1,M1,,1\n")
            .file("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon,location_type\n"
                    + "A0328,0328,БУЛ. К. ВЕЛИЧКОВ,0,0,0\n"
                    + "TB0328,0328,БУЛ. К. ВЕЛИЧКОВ (TB),0,0,0\n"
                    + "A2193,2193,УЛ. ПРОМИШЛЕНА,0,0,0\n"
                    + "M18,18,МЛАДОСТ III,0,0,0\n"
                    + "ST1,,СТАНЦИЯ,0,0,1\n")
            .parse();

    private final GtfsScheduleClient scheduleClient = mock(GtfsScheduleClient.class);
    private final LineRepository lines = mock(LineRepository.class);
    private final StopRepository stops = mock(StopRepository.class);
    private final ServiceDayRepository serviceDays = mock(ServiceDayRepository.class);
    private final TestClock clock = new TestClock(Instant.parse("2026-11-27T06:00:00Z"));
    private final TimetableService service = new TimetableService(scheduleClient, lines, stops, serviceDays,
            new CollectorProperties(true, Duration.ofSeconds(15), Duration.ofHours(6), Set.of("TB39"), 0,
                    new CollectorProperties.SummerTimetable("06-15", "09-14")), clock);

    @BeforeEach
    void fakeDatabase() {
        when(scheduleClient.fetch()).thenReturn(SCHEDULE);
        when(lines.sync(anyCollection())).thenAnswer(inv -> {
            Map<String, Short> ids = new HashMap<>();
            short next = 1;
            for (LineDefinition d : inv.<Collection<LineDefinition>>getArgument(0)) ids.put(d.routeId(), next++);
            return ids;
        });
    }

    private static GtfsRoute route(String id, int type) {
        return new GtfsRoute(id, "x", "", type, "");
    }

    @Test
    void transportTypesWithElectricBusOverride() {
        assertThat(service.transportType(route("A4", GtfsRoute.BUS))).isEqualTo(TransportType.BUS);
        assertThat(service.transportType(route("TM29", GtfsRoute.TRAM))).isEqualTo(TransportType.TRAM);
        assertThat(service.transportType(route("TB2", GtfsRoute.TROLLEYBUS))).isEqualTo(TransportType.TROLLEYBUS);
        assertThat(service.transportType(route("TB39", GtfsRoute.TROLLEYBUS))).isEqualTo(TransportType.BUS);
        assertThat(service.transportType(route("M1", GtfsRoute.METRO))).isNull();
        assertThat(service.transportType(route("F1", 4))).isNull(); // ferry: unexpected
    }

    @Test
    @SuppressWarnings("unchecked")
    void loadSyncsCollectedLinesAndStopsButNotMetro() {
        service.refreshIfDue();

        ArgumentCaptor<Collection<LineDefinition>> synced = ArgumentCaptor.forClass(Collection.class);
        verify(lines).sync(synced.capture());
        assertThat(synced.getValue()).containsExactly(
                new LineDefinition("A4", TransportType.BUS, "11"),
                new LineDefinition("TB2", TransportType.TROLLEYBUS, "11"),
                new LineDefinition("TM29", TransportType.TRAM, "11"),
                new LineDefinition("TB39", TransportType.BUS, "73"));

        ArgumentCaptor<Map<Short, String>> upserted = ArgumentCaptor.forClass(Map.class);
        verify(stops).upsert(upserted.capture());
        // the shared code 0328 is stored once, with the first name; metro platform and station are left out
        assertThat(upserted.getValue()).containsOnly(
                Map.entry((short) 328, "БУЛ. К. ВЕЛИЧКОВ"), Map.entry((short) 2193, "УЛ. ПРОМИШЛЕНА"));

        var snapshot = service.current().orElseThrow();
        assertThat(snapshot.stopCodeByStopId()).containsOnly(
                Map.entry("A0328", (short) 328), Map.entry("TB0328", (short) 328), Map.entry("A2193", (short) 2193));
        assertThat(snapshot.lineIdByRoute()).containsOnlyKeys("A4", "TB2", "TM29", "TB39");
        assertThat(snapshot.loadedAt()).isEqualTo(clock.instant());
    }

    @Test
    @SuppressWarnings("unchecked")
    void loadStoresEachDaysTimetableTypeFromYesterdayOnWithTheSummerDates() {
        service.refreshIfDue(); // Friday 2026-11-27; this timetable has no trips or end date

        ArgumentCaptor<Map<LocalDate, DayType>> days = ArgumentCaptor.forClass(Map.class);
        verify(serviceDays).save(days.capture(), eq(LocalDate.parse("2026-11-27")),
                eq(MonthDay.of(6, 15)), eq(MonthDay.of(9, 14)));
        assertThat(days.getValue()).hasSize(62) // yesterday to 60 days ahead
                .containsEntry(LocalDate.parse("2026-11-26"), DayType.WEEKDAY)
                .containsEntry(LocalDate.parse("2026-11-28"), DayType.WEEKEND)
                .containsEntry(LocalDate.parse("2026-11-30"), DayType.WEEKDAY)
                .containsEntry(LocalDate.parse("2027-01-26"), DayType.WEEKDAY);
    }

    @Test
    void reloadsOnlyWhenDue() {
        service.refreshIfDue();
        clock.advance(Duration.ofHours(1));
        service.refreshIfDue();
        verify(scheduleClient, times(1)).fetch();

        clock.advance(Duration.ofHours(5)); // 6 h since load: the refresh interval
        service.refreshIfDue();
        verify(scheduleClient, times(2)).fetch();
    }

    @Test
    void earlyRefreshWaitsAtLeast15MinutesAfterTheLastLoad() {
        service.refreshIfDue();
        service.requestEarlyRefresh();

        clock.advance(Duration.ofMinutes(10));
        service.refreshIfDue();
        verify(scheduleClient, times(1)).fetch();

        clock.advance(Duration.ofMinutes(5));
        service.refreshIfDue();
        verify(scheduleClient, times(2)).fetch();

        // the request was used up: no more reloads until the regular interval
        clock.advance(Duration.ofMinutes(30));
        service.refreshIfDue();
        verify(scheduleClient, times(2)).fetch();
    }

    @Test
    void failedReloadKeepsThePreviousTimetableAndRetries() {
        service.refreshIfDue();
        var first = service.current().orElseThrow();

        clock.advance(Duration.ofHours(6));
        when(scheduleClient.fetch()).thenThrow(new GtfsFeedException("server down"));
        service.refreshIfDue(); // must not throw
        assertThat(service.current()).containsSame(first);

        clock.advance(Duration.ofMinutes(5));
        doReturn(SCHEDULE).when(scheduleClient).fetch(); // when(...) would call the throwing stub
        service.refreshIfDue();
        assertThat(service.current().orElseThrow()).isNotSameAs(first);
    }

    @Test
    void nothingLoadedUntilTheFirstSuccess() {
        when(scheduleClient.fetch()).thenThrow(new GtfsFeedException("no network"));
        service.refreshIfDue();
        assertThat(service.current()).isEmpty();
        verify(stops, times(0)).upsert(anyMap());
    }
}
