package tracker.backend.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tracker.backend.TestClock;
import tracker.backend.gtfs.GtfsZip;
import tracker.backend.gtfs.ServiceAlert;
import tracker.backend.gtfs.StopPrediction;
import tracker.backend.gtfs.TripPrediction;
import tracker.backend.gtfs.VehiclePosition;
import tracker.backend.live.LiveData;
import tracker.backend.live.LiveFeeds;
import tracker.backend.timetable.TestGtfs;
import tracker.backend.timetable.TimetableImporter;

/**
 * The API with a small timetable in a real database, at 08:05 on Monday 2027-01-04. Bus 11 goes west at 08:00 from stop
 * 0008 and reaches 0007 at 08:20. It goes east after midnight, at 00:50 from 0007. Both run on Monday and Tuesday.
 */
@SpringBootTest(properties = {"timetable.enabled=false", "live.enabled=false"})
@Testcontainers
class ApiTest {

    private static final Instant NOW = Instant.parse("2027-01-04T06:05:00Z");

    @TestConfiguration
    static class FixedTime {
        @Bean
        @Primary
        Clock testClock() {
            return new TestClock(NOW);
        }
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer db = new PostgreSQLContainer("postgres:18.7");

    @TempDir Path dir;
    @Autowired TimetableImporter importer;
    @MockitoBean LiveFeeds liveFeeds;
    private MockMvc mvc;
    private static int loads;

    @BeforeEach
    void westboundBusIsFourMinutesLate(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        load(TestGtfs.small());
        when(liveFeeds.current()).thenReturn(new LiveData(
                Map.of("west", new TripPrediction("west", "A1", NOW,
                        List.of(new StopPrediction("A0007", Instant.parse("2027-01-04T06:24:00Z"), false)), false)),
                Map.of("west", new VehiclePosition("A2013", "west", "A1", 42.7001, 23.375, "A0007", NOW)),
                List.of(), NOW));
    }

    private void load(TestGtfs gtfs) {
        try (var zip = new GtfsZip(gtfs.writeTo(dir.resolve("gtfs.zip")))) {
            importer.replaceWith(zip, "test " + ++loads);
        }
    }

    private void nothingIsLive() {
        when(liveFeeds.current()).thenReturn(new LiveData(Map.of(), Map.of(), List.of(), null));
    }

    private ResultActions ok(String url) throws Exception {
        return mvc.perform(get(url)).andExpect(status().isOk());
    }

    @Test
    void listsStopsAndOnlyLinesWithTrips() throws Exception {
        ok("/api/stops").andExpect(jsonPath("$[*].code", contains("0007", "0008", "M7", "M8")))
                .andExpect(jsonPath("$[0].name").value("Запад")).andExpect(jsonPath("$[0].lat").value(42.7));
        ok("/api/lines").andExpect(jsonPath("$[*].routeId", contains("M1", "A1")))
                .andExpect(jsonPath("$[1].name").value("11")).andExpect(jsonPath("$[1].type").value("BUS"))
                .andExpect(jsonPath("$[1].color").value("#BE1E2D"));
    }

    @Test
    void stopShowsNextArrivalsByLineWithBothTimes() throws Exception {
        ok("/api/stops/0007/arrivals")
                .andExpect(jsonPath("$.stop.code").value("0007"))
                .andExpect(jsonPath("$.updatedAt").value("2027-01-04T06:05:00Z"))
                .andExpect(jsonPath("$.lines", hasSize(2)))
                .andExpect(jsonPath("$.lines[0].line.routeId").value("A1"))
                .andExpect(jsonPath("$.lines[0].direction").value(1))
                .andExpect(jsonPath("$.lines[0].arrivals", hasSize(1)))
                .andExpect(jsonPath("$.lines[0].arrivals[0].headsign").value("ЗАПАД"))
                .andExpect(jsonPath("$.lines[0].arrivals[0].gtfsTime").value("2027-01-04T06:24:00Z"))
                .andExpect(jsonPath("$.lines[0].arrivals[0].trafficTime").value("2027-01-04T06:24:00Z"))
                .andExpect(jsonPath("$.lines[0].arrivals[0].trafficAdjusted").value(false))
                .andExpect(jsonPath("$.lines[0].arrivals[0].live").value(true))
                // 24:50 in Monday's timetable is 00:50 on Tuesday
                .andExpect(jsonPath("$.lines[1].direction").value(0))
                .andExpect(jsonPath("$.lines[1].arrivals[*].gtfsTime", contains("2027-01-04T22:50:00Z")))
                .andExpect(jsonPath("$.lines[1].arrivals[0].live").value(false));
    }

    @Test
    void busThatHasLeftTheStopIsReplacedByTomorrows() throws Exception {
        ok("/api/stops/0008/arrivals")
                .andExpect(jsonPath("$.lines[?(@.direction == 1)].arrivals[*].gtfsTime", contains("2027-01-05T06:00:00Z")))
                .andExpect(jsonPath("$.lines[?(@.direction == 1)].arrivals[*].live", contains(false)));
    }

    @Test
    void withoutLiveDataTheStopFallsBackToTheTimetable() throws Exception {
        nothingIsLive();
        ok("/api/stops/0007/arrivals")
                .andExpect(jsonPath("$.updatedAt").value(nullValue()))
                .andExpect(jsonPath("$.lines[0].arrivals[0].gtfsTime").value("2027-01-04T06:20:00Z"))
                .andExpect(jsonPath("$.lines[0].arrivals[0].live").value(false));
    }

    @Test
    void metroStationHasTimetableTimes() throws Exception {
        ok("/api/stops/M7/arrivals").andExpect(jsonPath("$.lines[0].line.type").value("METRO"))
                .andExpect(jsonPath("$.lines[0].arrivals[0].gtfsTime").value("2027-01-04T07:00:00Z"));
    }

    @Test
    void lineShowsStopsInOrderArrivalsAndVehicles() throws Exception {
        ok("/api/lines/A1?dir=1")
                .andExpect(jsonPath("$.line.name").value("11"))
                .andExpect(jsonPath("$.direction").value(1))
                .andExpect(jsonPath("$.directions[*].headsign", contains("ИЗТОК", "ЗАПАД")))
                .andExpect(jsonPath("$.stops[*].stop.code", contains("0008", "0007")))
                .andExpect(jsonPath("$.stops[1].arrivals[0].live").value(true))
                .andExpect(jsonPath("$.vehicles", hasSize(1)))
                .andExpect(jsonPath("$.vehicles[0].vehicleId").value("A2013"))
                .andExpect(jsonPath("$.vehicles[0].tripId").value("west"))
                .andExpect(jsonPath("$.vehicles[0].nextStopCode").value("0007"))
                .andExpect(jsonPath("$.vehicles[0].progress").value(0.25))
                .andExpect(jsonPath("$.vehicles[0].bearing").value(270));
        ok("/api/lines/A1") // direction 0 by default
                .andExpect(jsonPath("$.stops[*].stop.code", contains("0007", "0008")))
                .andExpect(jsonPath("$.vehicles", hasSize(0)));
    }

    @Test
    void lineWithABranchShowsTheRouteThatRunsTodayOrTheOneThroughTheAskedStop() throws Exception {
        load(TestGtfs.small()
                .addRow("stops.txt", "A0010,0010,Отклонение,42.71,23.35,0")
                // two trips by way of 0010, but only on Saturday
                .addRow("trips.txt", "b1,A1,SAT,ИЗТОК,,").addRow("trips.txt", "b2,A1,SAT,ИЗТОК,,")
                .addRow("calendar_dates.txt", "SAT,20270109,1")
                .addRow("stop_times.txt", "b1,9:00:00,9:00:00,A0007,1").addRow("stop_times.txt", "b1,9:10:00,9:10:00,A0010,2")
                .addRow("stop_times.txt", "b1,9:20:00,9:20:00,A0008,3").addRow("stop_times.txt", "b2,10:00:00,10:00:00,A0007,1")
                .addRow("stop_times.txt", "b2,10:10:00,10:10:00,A0010,2").addRow("stop_times.txt", "b2,10:20:00,10:20:00,A0008,3"));
        ok("/api/lines/A1?dir=0").andExpect(jsonPath("$.stops[*].stop.code", contains("0007", "0008")));
        ok("/api/lines/A1?dir=0&stop=0010").andExpect(jsonPath("$.stops[*].stop.code", contains("0007", "0010", "0008")));
        ok("/api/lines/A1?dir=0&stop=9999").andExpect(jsonPath("$.stops[*].stop.code", contains("0007", "0008")));
    }

    @Test
    void mapShowsTheVehiclesOfAllLines() throws Exception {
        ok("/api/vehicles").andExpect(jsonPath("$.updatedAt").value("2027-01-04T06:05:00Z"))
                .andExpect(jsonPath("$.vehicles", hasSize(1)))
                .andExpect(jsonPath("$.vehicles[0].routeId").value("A1"))
                .andExpect(jsonPath("$.vehicles[0].direction").value(1))
                .andExpect(jsonPath("$.vehicles[0].headsign").value("ЗАПАД"))
                .andExpect(jsonPath("$.vehicles[0].lat").value(42.7001))
                .andExpect(jsonPath("$.vehicles[0].bearing").value(270));
    }

    @Test
    void mapShowsTheRoutesOfAllLinesOrOne() throws Exception {
        ok("/api/paths").andExpect(jsonPath("$[*].routeId", contains("A1", "A1", "M1")))
                .andExpect(jsonPath("$[*].direction", contains(0, 1, 0)))
                .andExpect(jsonPath("$[0].points[*][1]", contains(23.3, 23.4)))
                .andExpect(header().string("Cache-Control", containsString("max-age=3600")));
        // Without a path in the data: straight from stop to stop
        ok("/api/lines/A1/path?dir=1").andExpect(jsonPath("$.points[*][1]", contains(23.4, 23.3)));
        mvc.perform(get("/api/lines/M1/path?dir=1")).andExpect(status().isNotFound());

        load(TestGtfs.small().file("shapes.txt", """
                shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence
                P1,42.70,23.30,1
                P1,42.72,23.35,2
                P1,42.70,23.40,3
                P1,42.70,23.60,4
                """));
        // A new timetable is used at once, and the part after the last stop is cut off
        ok("/api/paths").andExpect(jsonPath("$[0].points[*][1]", contains(23.3, 23.35, 23.4)));
    }

    @Test
    void alertsAreMergedAndShownAtTheirLinesAndStops() throws Exception {
        when(liveFeeds.current()).thenReturn(new LiveData(Map.of(), Map.of(), List.of(
                alert("2", "Ремонт", "A1"), alert("1", "Ремонт", "TB2"), alert("3", "Метро", "M1")), null));
        ok("/api/alerts").andExpect(jsonPath("$[*].id", contains("1", "3")))
                .andExpect(jsonPath("$[0].effect").value("DETOUR"))
                .andExpect(jsonPath("$[0].text.bg").value("Ремонт"))
                .andExpect(jsonPath("$[0].lines[*].name", contains("11", "2")));
        ok("/api/stops/0007/arrivals").andExpect(jsonPath("$.alerts[*].text.bg", contains("Ремонт")));
        ok("/api/stops/M7/arrivals").andExpect(jsonPath("$.alerts[*].text.bg", contains("Метро")));
        ok("/api/lines/A1").andExpect(jsonPath("$.alerts[*].text.bg", contains("Ремонт")));
    }

    private static ServiceAlert alert(String id, String text, String routeId) {
        return new ServiceAlert(id, "DETOUR", List.of(), List.of(routeId), List.of(), Map.of(), Map.of("bg", text));
    }

    @Test
    void unknownStopsLinesAndDirectionsAreNotFound() throws Exception {
        mvc.perform(get("/api/stops/9999/arrivals")).andExpect(status().isNotFound()).andExpect(status().reason(containsString("9999")));
        mvc.perform(get("/api/stops/9999/stream")).andExpect(status().isNotFound());
        mvc.perform(get("/api/lines/NOPE/stream")).andExpect(status().isNotFound());
        mvc.perform(get("/api/lines/NOPE")).andExpect(status().isNotFound());
        mvc.perform(get("/api/lines/M1?dir=1")).andExpect(status().isNotFound()); // only runs one way
        mvc.perform(get("/api/lines/A1?dir=x")).andExpect(status().isBadRequest());
    }

    @Test
    void webAppOnAnotherAddressMayReadTheApi() throws Exception {
        mvc.perform(get("/api/lines").header("Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Origin", "*"));
    }
}
