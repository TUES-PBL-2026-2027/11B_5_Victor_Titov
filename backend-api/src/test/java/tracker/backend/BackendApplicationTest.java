package tracker.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Starts the whole application against a real PostgreSQL in Docker, with the Flyway migrations applied. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {"timetable.enabled=false", "live.enabled=false"}) // no downloads during tests
@Testcontainers
class BackendApplicationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer db = new PostgreSQLContainer("postgres:18.7");

    @Autowired JdbcClient jdbc;
    @Autowired Environment environment;

    @BeforeEach
    void oneTramTrip() {
        jdbc.sql("TRUNCATE route, trip, stop, stop_time, shape_point, service_date").update();
        jdbc.sql("INSERT INTO route VALUES ('TM29', '11', 'Kniazhevo - Iliyantsi', 0, 'F7941D')").update();
        jdbc.sql("INSERT INTO trip VALUES ('t1', 'TM29', 's1', 0, 'Iliyantsi', NULL)").update();
        jdbc.sql("INSERT INTO stop VALUES ('TM0744', '0744', 'Stop', 42.7, 23.3)").update();
    }

    @Test
    void reportsHealthyWithItsDatabase() {
        String health = RestClient.create("http://localhost:" + environment.getProperty("local.server.port"))
                .get().uri("/actuator/health").retrieve().body(String.class);
        assertThat(health).contains("\"status\":\"UP\"", "\"database\":\"PostgreSQL\"");
    }

    @Test
    void storesTimesAfterMidnight() {
        addStopTime("t1", "TM0744", 25 * 3600 + 600);
        assertThat(jdbc.sql("SELECT arrival_s FROM stop_time").query(Integer.class).single()).isEqualTo(90_600);
    }

    @Test
    void platformsOfDifferentTransportCanShareAStopCode() {
        jdbc.sql("INSERT INTO stop VALUES ('A0744', '0744', 'Stop', 42.7, 23.3)").update();
        assertThat(jdbc.sql("SELECT stop_id FROM stop WHERE stop_code = '0744'").query(String.class).list())
                .containsExactlyInAnyOrder("A0744", "TM0744");
    }

    @Test
    void refusesStopTimesOfUnknownTripsAndStops() {
        assertThatThrownBy(() -> addStopTime("nope", "TM0744", 0)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> addStopTime("t1", "nope", 0)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private void addStopTime(String tripId, String stopId, int seconds) {
        jdbc.sql("INSERT INTO stop_time VALUES (?, 1, ?, ?, ?)").params(tripId, stopId, seconds, seconds).update();
    }
}
