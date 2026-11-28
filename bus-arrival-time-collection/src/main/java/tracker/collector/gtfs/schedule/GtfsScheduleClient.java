package tracker.collector.gtfs.schedule;

import java.io.ByteArrayInputStream;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import tracker.collector.gtfs.GtfsClientConfig;
import tracker.collector.gtfs.GtfsFeedException;

/** Downloads Sofia's static timetable (~20 MB ZIP) and reads lines, stops and stop times from it. */
@Component
public class GtfsScheduleClient {

    private final RestClient http;

    public GtfsScheduleClient(@Qualifier(GtfsClientConfig.STATIC) RestClient http) {
        this.http = http;
    }

    public GtfsSchedule fetch() {
        // Download completely before parsing, so the parse (several seconds on a small machine)
        // doesn't count against the download's read timeout
        byte[] zip = http.get().uri("/static").exchange((request, response) -> {
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new GtfsFeedException("Static GTFS download failed: HTTP " + response.getStatusCode().value());
            }
            return response.getBody().readAllBytes();
        });
        return GtfsScheduleParser.parse(new ByteArrayInputStream(zip));
    }
}
