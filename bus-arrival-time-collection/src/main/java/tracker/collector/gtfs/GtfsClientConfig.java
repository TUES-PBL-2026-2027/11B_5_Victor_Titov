package tracker.collector.gtfs;

import java.net.http.HttpClient;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class GtfsClientConfig {

    /** HTTP client shared by all Sofia GTFS feed clients. */
    @Bean
    RestClient gtfsRestClient(RestClient.Builder builder, GtfsProperties properties) {
        return createRestClient(builder, properties);
    }

    public static RestClient createRestClient(RestClient.Builder builder, GtfsProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        var requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());
        return builder
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .defaultHeader("User-Agent", "bus-arrival-time-collection")
                .build();
    }
}
