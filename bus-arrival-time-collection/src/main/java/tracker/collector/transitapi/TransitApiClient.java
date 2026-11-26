package tracker.collector.transitapi;

import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Talks to the external transit API. */
@Component
public class TransitApiClient {

    private final RestClient restClient;

    public TransitApiClient(RestClient.Builder builder, TransitApiProperties properties) {
        this.restClient = builder.baseUrl(properties.baseUrl()).build();
    }

    /** One expected arrival as reported by the transit API. */
    public record Arrival(String line, OffsetDateTime expectedAt) {
    }

    public List<Arrival> fetchArrivals(String stopCode) {
        // TODO: replace the path and response mapping with the real API's format, e.g.
        // return restClient.get()
        //         .uri("/stops/{code}/arrivals", stopCode)
        //         .retrieve()
        //         .body(new ParameterizedTypeReference<List<Arrival>>() {});
        return List.of();
    }
}
