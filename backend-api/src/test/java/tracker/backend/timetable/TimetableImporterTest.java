package tracker.backend.timetable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tracker.backend.gtfs.GtfsFeedException;
import tracker.backend.gtfs.GtfsZip;

@SpringBootTest(webEnvironment = WebEnvironment.NONE, properties = {"timetable.enabled=false", "live.enabled=false"})
@Testcontainers
class TimetableImporterTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer db = new PostgreSQLContainer("postgres:18.7");

    @TempDir Path dir;
    @Autowired TimetableImporter importer;
    @Autowired TimetableRepository timetable;
    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager transactions;

    @BeforeEach
    void empty() {
        jdbc.sql("TRUNCATE route, trip, stop, stop_time, shape_point, service_date, timetable_import").update();
    }

    private void load(TestGtfs gtfs, String fingerprint) {
        try (var zip = new GtfsZip(gtfs.writeTo(dir.resolve("gtfs.zip")))) {
            importer.replaceWith(zip, fingerprint);
        }
    }

    private List<String> query(String sql) {
        return jdbc.sql(sql).query(String.class).list();
    }

    @Test
    void storesLinesWithElectricBusesAsBuses() {
        load(TestGtfs.small(), "v1");
        assertThat(query("SELECT concat_ws('|', route_id, route_short_name, route_long_name, route_type, route_color) FROM route ORDER BY 1"))
                .containsExactly("A1|11|Изток, Запад|3|BE1E2D", "M1|M1|1", "TB2|2|11", "TB35|60|3");
    }

    @Test
    void storesOnlyUsedStopsAndKeepsMetroCodesApart() {
        load(TestGtfs.small(), "v1");
        assertThat(query("SELECT stop_id || '=' || stop_code FROM stop ORDER BY 1"))
                .containsExactly("A0007=0007", "A0008=0008", "M7=M7", "M8=M8");
    }

    @Test
    void padsShortCodesAndNamesNamelessStops() {
        load(TestGtfs.small().addRow("stops.txt", "A12,12,,42.7,23.3,0")
                .addRow("stop_times.txt", "west,8:30:00,8:30:00,A12,3"), "v1");
        assertThat(query("SELECT stop_code || '=' || stop_name FROM stop WHERE stop_id = 'A12'")).containsExactly("0012=0012");
    }

    @Test
    void storesTripsWithDirectionsAndTimesInOrder() {
        load(TestGtfs.small(), "v1");
        assertThat(query("SELECT trip_id || '=' || direction_id FROM trip ORDER BY 1")).containsExactly("east=0", "metro=0", "west=1");
        assertThat(query("SELECT concat_ws('|', stop_sequence, stop_id, arrival_s, departure_s) FROM stop_time WHERE trip_id = 'east' ORDER BY stop_sequence"))
                .containsExactly("1|A0007|89400|89400", "2|A0008|90600|90660");
        assertThat(query("SELECT concat_ws('|', shape_id, seq, lat, lon) FROM shape_point ORDER BY seq"))
                .containsExactly("P1|1|42.7|23.3", "P1|2|42.7|23.4");
        assertThat(query("SELECT service_id || date FROM service_date ORDER BY 1")).containsExactly("S12027-01-04", "S12027-01-05");
    }

    @Test
    void weeklyRulesAndRemovedDatesWorkIfSofiaStartsUsingThem() {
        load(TestGtfs.small()
                .file("calendar.txt", """
                        service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                        S1,1,1,0,0,0,0,0,20270111,20270119
                        """)
                .addRow("calendar_dates.txt", "S1,20270112,2"), "v1");
        assertThat(query("SELECT date::text FROM service_date ORDER BY 1"))
                .containsExactly("2027-01-04", "2027-01-05", "2027-01-11", "2027-01-18", "2027-01-19");
    }

    @Test
    void leavesOutRowsThatReferToUnknownThings() {
        load(TestGtfs.small().addRow("trips.txt", "lost,NOROUTE,S1,,,").addRow("stop_times.txt", "nobody,8:00:00,8:00:00,A0007,1")
                .addRow("stop_times.txt", "west,8:30:00,8:30:00,NOSTOP,3"), "v1");
        assertThat(query("SELECT trip_id FROM trip ORDER BY 1")).containsExactly("east", "metro", "west");
        assertThat(query("SELECT count(*) FROM stop_time")).containsExactly("6");
    }

    @Test
    void countsTripsTheTimetableDoesNotHave() {
        load(TestGtfs.small(), "v1");
        assertThat(timetable.countUnknownTrips(List.of("east", "west", "new1", "new2"))).isEqualTo(2);
        assertThat(timetable.countUnknownTrips(List.of())).isZero();
    }

    @Test
    void newTimetableReplacesTheOldOne() {
        load(TestGtfs.small(), "v1");
        load(TestGtfs.small().file("trips.txt", "trip_id,route_id,service_id\neast,A1,S1\n"), "v2");
        assertThat(query("SELECT trip_id FROM trip")).containsExactly("east");
        assertThat(query("SELECT stop_id FROM stop ORDER BY 1")).containsExactly("A0007", "A0008");
        assertThat(importer.current()).get().extracting(TimetableImport::fingerprint).isEqualTo("v2");
    }

    @Test
    void failedImportKeepsTheOldTimetable() {
        load(TestGtfs.small(), "v1");
        // Each fails at a different point: a missing file, no trips, and a duplicate found only while writing
        assertThatThrownBy(() -> load(TestGtfs.small().without("stop_times.txt"), "v2")).isInstanceOf(GtfsFeedException.class);
        assertThatThrownBy(() -> load(TestGtfs.small().file("trips.txt", "trip_id,route_id,service_id\n"), "v2"))
                .isInstanceOf(GtfsFeedException.class);
        assertThatThrownBy(() -> load(TestGtfs.small().addRow("shapes.txt", "P1,42.7,23.4,2"), "v2"))
                .hasStackTraceContaining("duplicate key");
        assertThat(importer.current()).get().extracting(TimetableImport::fingerprint).isEqualTo("v1");
        assertThat(query("SELECT count(*) FROM stop_time")).containsExactly("6");
    }

    @Test
    void readersAreNotBlockedAndSeeTheOldTimetableDuringAnImport() {
        load(TestGtfs.small(), "v1");
        new TransactionTemplate(transactions).executeWithoutResult(t -> {
            load(TestGtfs.small().file("trips.txt", "trip_id,route_id,service_id\neast,A1,S1\n"), "v2"); // not committed yet
            List<String> seen = CompletableFuture
                    .supplyAsync(() -> query("SELECT trip_id FROM trip ORDER BY 1"))
                    .orTimeout(5, TimeUnit.SECONDS).join();
            assertThat(seen).containsExactly("east", "metro", "west");
        });
        assertThat(query("SELECT trip_id FROM trip")).containsExactly("east");
    }
}
