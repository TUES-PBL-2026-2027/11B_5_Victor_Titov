package tracker.collector.transitapi;

import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import tracker.collector.line.TransportType;

/** Talks to the external transit API. */
@Component
public class TransitApiClient {

    private final RestClient restClient;

    public TransitApiClient(RestClient.Builder builder, TransitApiProperties properties) {
        this.restClient = builder.baseUrl(properties.baseUrl()).build();
    }

    /** A vehicle that has arrived at a stop. */
    public record DetectedArrival(TransportType type, String line, OffsetDateTime arrivedAt) {
    }

    public List<DetectedArrival> fetchArrivals(short stopCode) {
        // TODO: call the real API, e.g.
        //   restClient.get().uri("/stops/{code}/arrivals", stopCode).retrieve().body(...)
        // and turn its response into actual arrivals (e.g. from predictions that have expired).
        return List.of();
    }
}
