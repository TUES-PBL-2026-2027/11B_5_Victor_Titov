package tracker.backend.gtfs;

import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Downloads Sofia's timetable (static GTFS, a ~20 MB ZIP). */
@Component
public class StaticGtfsClient {

    private final RestClient http;

    public StaticGtfsClient(RestClient.Builder builder, GtfsProperties properties) {
        var requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build());
        requestFactory.setReadTimeout(properties.staticReadTimeout());
        http = builder.baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .defaultHeader("User-Agent", "sofia-transport-backend")
                .build();
    }

    public void download(Path target) {
        http.get().uri("/static").exchange((request, response) -> {
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new GtfsFeedException("Timetable download failed: HTTP " + response.getStatusCode().value());
            }
            return Files.copy(response.getBody(), target, StandardCopyOption.REPLACE_EXISTING);
        });
    }
}
