package tracker.backend.gtfs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.sun.net.httpserver.HttpServer;

/** The live feeds against a real local HTTP server. The timetable download is covered by TimetableServiceTest. */
class GtfsClientTest {

    private final List<String> paths = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile long delayMillis;
    private volatile byte[] body = FeedMessage.newBuilder()
            .setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(1)).build().toByteArray();
    private HttpServer server;
    private GtfsClient client;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        client = new GtfsClient(RestClient.builder(), new GtfsProperties("http://127.0.0.1:" + server.getAddress().getPort()
                + "/api/v1", Duration.ofSeconds(2), Duration.ofMillis(300), Duration.ofSeconds(5)));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void eachFeedComesFromItsOwnPath() {
        client.fetchTripPredictions();
        client.fetchVehiclePositions();
        client.fetchAlerts();
        assertThat(paths).containsExactly("/api/v1/trip-updates", "/api/v1/vehicle-positions", "/api/v1/alerts");
    }

    @Test
    void errorsEmptyAnswersAndSlowServersAreFailures() {
        status = 503;
        assertThatThrownBy(client::fetchTripPredictions).isInstanceOf(RestClientException.class);
        status = 200;
        body = new byte[0];
        assertThatThrownBy(client::fetchTripPredictions).isInstanceOf(GtfsFeedException.class).hasMessageContaining("Empty");
        delayMillis = 1000; // last, because the test server handles one request at a time
        assertThatThrownBy(client::fetchTripPredictions).isInstanceOf(RestClientException.class);
    }
}
