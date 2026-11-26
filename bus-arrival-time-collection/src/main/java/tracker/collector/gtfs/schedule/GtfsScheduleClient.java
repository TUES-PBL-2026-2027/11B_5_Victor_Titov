package tracker.collector.gtfs.schedule;

import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import tracker.collector.gtfs.GtfsFeedException;

/** Downloads Sofia's static timetable (~20 MB ZIP) and reads lines and stops from it. */
@Component
public class GtfsScheduleClient {

    private final RestClient http;

    public GtfsScheduleClient(RestClient gtfsRestClient) {
        this.http = gtfsRestClient;
    }

    public GtfsSchedule fetch() {
        // Stream the ZIP straight into the parser instead of holding all 20 MB in memory
        return http.get().uri("/static").exchange((request, response) -> {
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new GtfsFeedException("Static GTFS download failed: HTTP " + response.getStatusCode().value());
            }
            return GtfsScheduleParser.parse(response.getBody());
        });
    }
}
