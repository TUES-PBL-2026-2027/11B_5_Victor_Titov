package tracker.collector.gtfs.realtime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import tracker.collector.gtfs.GtfsClientConfig;
import tracker.collector.gtfs.GtfsFeedException;

/**
 * Downloads Sofia's live feeds. Each call fetches the whole city in one request.
 * The server regenerates the feeds about every 15 seconds; trip-updates is ~1 MB.
 */
@Component
public class GtfsRealtimeClient {

    private final RestClient http;

    public GtfsRealtimeClient(@Qualifier(GtfsClientConfig.REALTIME) RestClient http) {
        this.http = http;
    }

    /** Predicted arrivals at upcoming stops, for buses, trams and trolleybuses (no metro). */
    public RealtimeFeed<TripPrediction> fetchTripUpdates() {
        return GtfsRealtimeParser.tripUpdates(download("/trip-updates"));
    }

    /** Live vehicle locations with congestion level and occupancy. */
    public RealtimeFeed<VehiclePosition> fetchVehiclePositions() {
        return GtfsRealtimeParser.vehiclePositions(download("/vehicle-positions"));
    }

    /** Current service changes, including the metro. */
    public RealtimeFeed<ServiceAlert> fetchAlerts() {
        return GtfsRealtimeParser.alerts(download("/alerts"));
    }

    private byte[] download(String path) {
        byte[] body = http.get().uri(path).retrieve().body(byte[].class);
        if (body == null || body.length == 0) {
            throw new GtfsFeedException("Empty response from " + path);
        }
        return body;
    }
}
