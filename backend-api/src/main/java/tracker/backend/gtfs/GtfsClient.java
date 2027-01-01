package tracker.backend.gtfs;

import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Downloads Sofia's timetable and live feeds. Each feed covers the whole city. */
@Component
public class GtfsClient {

    private final RestClient live;
    private final RestClient timetable;

    public GtfsClient(RestClient.Builder builder, GtfsProperties properties) {
        live = create(builder, properties, properties.liveReadTimeout());
        timetable = create(builder, properties, properties.staticReadTimeout());
    }

    private static RestClient create(RestClient.Builder builder, GtfsProperties properties, Duration readTimeout) {
        var requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build());
        requestFactory.setReadTimeout(readTimeout);
        return builder.clone().baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .defaultHeader("User-Agent", "sofia-transport-backend")
                .build();
    }

    /** The static GTFS, a ~20 MB ZIP. */
    public void downloadTimetable(Path target) {
        timetable.get().uri("/static").exchange((request, response) -> {
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new GtfsFeedException("Timetable download failed: HTTP " + response.getStatusCode().value());
            }
            return Files.copy(response.getBody(), target, StandardCopyOption.REPLACE_EXISTING);
        });
    }

    /** Predicted arrivals of buses, trams and trolleybuses. The metro has none. */
    public RealtimeFeed<TripPrediction> fetchTripPredictions() {
        return GtfsRealtimeParser.tripPredictions(download("/trip-updates"));
    }

    public RealtimeFeed<VehiclePosition> fetchVehiclePositions() {
        return GtfsRealtimeParser.vehiclePositions(download("/vehicle-positions"));
    }

    public RealtimeFeed<ServiceAlert> fetchAlerts() {
        return GtfsRealtimeParser.alerts(download("/alerts"));
    }

    private byte[] download(String path) {
        byte[] body = live.get().uri(path).retrieve().body(byte[].class);
        if (body == null || body.length == 0) {
            throw new GtfsFeedException("Empty response from " + path);
        }
        return body;
    }
}
