package tracker.backend.timetable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.health.contributor.Status;
import org.springframework.web.client.RestClient;

import com.sun.net.httpserver.HttpServer;

import tracker.backend.TestClock;
import tracker.backend.gtfs.GtfsProperties;
import tracker.backend.gtfs.GtfsClient;

/** When the timetable is downloaded and imported, against a real local HTTP server. */
class TimetableServiceTest {

    private final TestClock clock = new TestClock(Instant.parse("2027-01-04T06:00:00Z"));
    private final TimetableImporter importer = mock(TimetableImporter.class);
    @TempDir Path dir;
    private HttpServer server;
    private byte[] response;
    private int status = 200;
    private int downloads;

    @BeforeEach
    void startServer() throws IOException {
        publish(TestGtfs.small());
        when(importer.current()).thenReturn(Optional.empty());
        when(importer.replaceWith(any(), anyString()))
                .thenAnswer(call -> new TimetableImport(call.getArgument(1), clock.instant()));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/static", exchange -> {
            downloads++;
            exchange.sendResponseHeaders(status, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void publish(TestGtfs gtfs) throws IOException {
        response = Files.readAllBytes(gtfs.writeTo(dir.resolve("published.zip")));
    }

    private TimetableService service(String... electricBusRoutes) {
        var gtfs = new GtfsProperties("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1",
                Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(5));
        return new TimetableService(new GtfsClient(RestClient.builder(), gtfs), importer,
                new TimetableProperties(true, Duration.ofHours(6), Set.of(electricBusRoutes)), clock);
    }

    private void verifyImports(int count) {
        verify(importer, times(count)).replaceWith(any(), anyString());
    }

    @Test
    void checksEverySixHoursAndImportsOnlyChanges() throws IOException {
        var service = service();
        service.refreshIfDue();
        verifyImports(1);

        clock.advance(Duration.ofHours(5));
        service.refreshIfDue();
        assertThat(downloads).isEqualTo(1);

        clock.advance(Duration.ofHours(1));
        service.refreshIfDue();
        assertThat(downloads).isEqualTo(2);
        verifyImports(1);

        publish(TestGtfs.small().addRow("stops.txt", "A0010,0010,Нова,42.7,23.3,0"));
        clock.advance(Duration.ofHours(6));
        service.refreshIfDue();
        verifyImports(2);
    }

    @Test
    void restartDoesNotImportTheSameTimetableAgainUnlessSettingsChanged() {
        var first = service();
        first.refreshIfDue();
        when(importer.current()).thenReturn(Optional.of(first.status().current()));

        service().refreshIfDue();
        verifyImports(1);
        service("TB35").refreshIfDue();
        verifyImports(2);
    }

    @Test
    void failureKeepsTheTimetableAndIsRetriedAtTheNextRun() {
        var service = service();
        service.refreshIfDue();
        TimetableImport loaded = service.status().current();

        status = 503;
        clock.advance(Duration.ofHours(6));
        service.refreshIfDue();
        assertThat(service.status().current()).isEqualTo(loaded);
        assertThat(service.status().lastError()).contains("HTTP 503");

        status = 200;
        clock.advance(Duration.ofMinutes(5));
        service.refreshIfDue();
        assertThat(service.status().lastError()).isNull();
        assertThat(service.status().lastChecked()).isEqualTo(clock.instant());
    }

    @Test
    void canBeAskedToCheckEarlyButNotConstantly() {
        var service = service();
        service.refreshIfDue();
        service.checkSoon();
        clock.advance(Duration.ofMinutes(10));
        service.refreshIfDue();
        assertThat(downloads).isEqualTo(1);
        clock.advance(Duration.ofMinutes(5));
        service.refreshIfDue();
        assertThat(downloads).isEqualTo(2);
        clock.advance(Duration.ofMinutes(20));
        service.refreshIfDue();
        assertThat(downloads).isEqualTo(2); // asked once, so checked once
    }

    @Test
    void somethingOtherThanAZipIsAnErrorNotATimetable() {
        response = "<html>Maintenance</html>".getBytes();
        var service = service();
        service.refreshIfDue();
        assertThat(service.status().lastError()).contains("not a readable ZIP");
        verifyImports(0);
    }

    @Test
    void healthShowsAMissingOrOutdatedTimetable() {
        var service = service();
        var health = new TimetableHealthIndicator(service, clock);
        status = 503;
        service.refreshIfDue();
        assertThat(health.health().getStatus()).isEqualTo(Status.UNKNOWN); // still starting
        clock.advance(Duration.ofMinutes(6));
        assertThat(health.health().getStatus()).isEqualTo(Status.DOWN);

        status = 200;
        service.refreshIfDue();
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);

        status = 503;
        clock.advance(Duration.ofHours(23));
        service.refreshIfDue();
        assertThat(health.health().getStatus()).isEqualTo(Status.UP); // a failed check alone is not a problem yet
        clock.advance(Duration.ofHours(2));
        assertThat(health.health().getStatus()).isEqualTo(Status.DOWN);
    }
}
