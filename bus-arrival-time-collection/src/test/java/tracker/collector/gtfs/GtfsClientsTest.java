package tracker.collector.gtfs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.TripDescriptor;
import com.google.transit.realtime.GtfsRealtime.TripUpdate;
import com.sun.net.httpserver.HttpServer;

import tracker.collector.gtfs.realtime.GtfsRealtimeClient;
import tracker.collector.gtfs.schedule.GtfsScheduleClient;
import tracker.collector.gtfs.schedule.TestGtfsZip;

/** The feed clients against a real local HTTP server, using the app's own HTTP client setup. */
class GtfsClientsTest {

    private record Response(int status, byte[] body) {
    }

    private final Map<String, Response> responses = new ConcurrentHashMap<>();
    private final List<String> userAgents = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private RestClient http;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            userAgents.add(exchange.getRequestHeaders().getFirst("User-Agent"));
            Response r = responses.getOrDefault(exchange.getRequestURI().getPath(), new Response(404, new byte[0]));
            exchange.sendResponseHeaders(r.status(), r.body().length == 0 ? -1 : r.body().length);
            if (r.body().length > 0) exchange.getResponseBody().write(r.body());
            exchange.close();
        });
        server.start();
        http = GtfsClientConfig.createRestClient(RestClient.builder(), new GtfsProperties(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1", Duration.ofSeconds(2), Duration.ofSeconds(5), null),
                Duration.ofSeconds(5));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static byte[] tripUpdatesFeed(String... tripIds) {
        var feed = FeedMessage.newBuilder().setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(1_795_681_989L));
        for (String id : tripIds) {
            feed.addEntity(FeedEntity.newBuilder().setId(id).setTripUpdate(TripUpdate.newBuilder()
                    .setTrip(TripDescriptor.newBuilder().setTripId(id).setRouteId("A4"))));
        }
        return feed.build().toByteArray();
    }

    @Test
    void realtimeFeedsAreDownloadedFromTheirPathsAndParsed() {
        responses.put("/api/v1/trip-updates", new Response(200, tripUpdatesFeed("T1", "T2")));
        responses.put("/api/v1/vehicle-positions", new Response(200, FeedMessage.newBuilder()
                .setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0")).build().toByteArray()));
        responses.put("/api/v1/alerts", new Response(200, FeedMessage.newBuilder()
                .setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0")).build().toByteArray()));
        var client = new GtfsRealtimeClient(http);

        assertThat(client.fetchTripUpdates().entities()).extracting(t -> t.tripId()).containsExactly("T1", "T2");
        assertThat(client.fetchVehiclePositions().entities()).isEmpty();
        assertThat(client.fetchAlerts().entities()).isEmpty();
        assertThat(userAgents).containsOnly("bus-arrival-time-collection");
    }

    @Test
    void serverErrorIsReported() {
        responses.put("/api/v1/trip-updates", new Response(503, new byte[0]));
        assertThatThrownBy(() -> new GtfsRealtimeClient(http).fetchTripUpdates())
                .isInstanceOf(HttpServerErrorException.class);
    }

    @Test
    void emptyResponseIsAnError() {
        responses.put("/api/v1/trip-updates", new Response(200, new byte[0]));
        assertThatThrownBy(() -> new GtfsRealtimeClient(http).fetchTripUpdates())
                .isInstanceOf(GtfsFeedException.class).hasMessageContaining("Empty response");
    }

    @Test
    void staticFeedIsStreamedAndParsed() throws IOException {
        InputStream zip = TestGtfsZip.sofia()
                .file("routes.txt", "route_id,route_short_name,route_long_name,route_type\nA4,11,,3\n")
                .file("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon\nA0328,0328,X,0,0\n")
                .stream();
        var bytes = new ByteArrayOutputStream();
        zip.transferTo(bytes);
        responses.put("/api/v1/static", new Response(200, bytes.toByteArray()));

        var schedule = new GtfsScheduleClient(http).fetch();
        assertThat(schedule.routes()).extracting(r -> r.routeId()).containsExactly("A4");
        assertThat(schedule.stops()).extracting(s -> s.code()).containsExactly("0328");
    }

    @Test
    void staticFeedHttpErrorIsAFeedException() {
        assertThatThrownBy(() -> new GtfsScheduleClient(http).fetch()) // nothing registered: 404
                .isInstanceOf(GtfsFeedException.class).hasMessageContaining("404");
    }
}
