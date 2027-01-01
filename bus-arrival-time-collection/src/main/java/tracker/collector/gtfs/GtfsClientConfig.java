package tracker.collector.gtfs;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class GtfsClientConfig {

    public static final String REALTIME = "gtfsRealtimeRestClient";
    public static final String STATIC = "gtfsStaticRestClient";

    /** For the live feeds (~1 MB each, every 15 s). */
    @Bean(REALTIME)
    RestClient gtfsRealtimeRestClient(RestClient.Builder builder, GtfsProperties properties) {
        return createRestClient(builder, properties, properties.readTimeout());
    }

    /** For the timetable ZIP (~20 MB), with a longer limit since the read timeout covers the whole download. */
    @Bean(STATIC)
    RestClient gtfsStaticRestClient(RestClient.Builder builder, GtfsProperties properties) {
        return createRestClient(builder, properties, properties.staticReadTimeout());
    }

    public static RestClient createRestClient(RestClient.Builder builder, GtfsProperties properties, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        var requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);
        return builder
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .defaultHeader("User-Agent", "bus-arrival-time-collection")
                .build();
    }
}
