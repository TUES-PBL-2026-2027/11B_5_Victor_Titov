package tracker.collector.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import com.sun.net.httpserver.HttpServer;

/** The weather client against a local HTTP server that answers like Open-Meteo. */
class OpenMeteoClientTest {

    // Shortened from a real answer for Sofia on 2026-11-29 (UTC), with one value missing
    private static final String SNOWY_HOURS = """
            {"latitude":42.73,"longitude":23.34,"utc_offset_seconds":0,"timezone":"GMT",
             "hourly_units":{"time":"unixtime","temperature_2m":"°C","precipitation":"mm","snowfall":"cm","snow_depth":"m","weather_code":"wmo code"},
             "hourly":{"time":[1795910400,1795914000,1795917600],
                       "temperature_2m":[-1.5,-2.0,null],
                       "precipitation":[0.70,0.80,0.00],
                       "snowfall":[0.49,0.56,0.00],
                       "snow_depth":[0.03,0.04,0.17],
                       "weather_code":[71,73,3]}}""";

    private final List<String> queries = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private volatile int status = 200;
    private volatile String body = SNOWY_HOURS;
    private OpenMeteoClient client;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/forecast", exchange -> {
            queries.add(URLDecoder.decode(exchange.getRequestURI().getRawQuery(), StandardCharsets.UTF_8));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        client = new OpenMeteoClient(RestClient.builder(), new WeatherProperties(true,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", 42.6977, 23.3219,
                Duration.ofHours(1), Duration.ofSeconds(2), Duration.ofSeconds(5)));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void readsHourlyValuesAndConvertsSnowDepthToCentimetres() {
        List<WeatherReading> readings = client.fetchHourly(LocalDate.parse("2026-11-28"), LocalDate.parse("2026-11-29"));

        assertThat(readings).containsExactly(
                new WeatherReading(Instant.parse("2026-11-29T00:00:00Z"), -1.5, 0.7, 0.49, (short) 3, (short) 71),
                new WeatherReading(Instant.parse("2026-11-29T01:00:00Z"), -2.0, 0.8, 0.56, (short) 4, (short) 73),
                new WeatherReading(Instant.parse("2026-11-29T02:00:00Z"), null, 0.0, 0.0, (short) 17, (short) 3));
        assertThat(queries).singleElement().satisfies(q -> assertThat(q.split("&")).contains(
                "latitude=42.6977", "longitude=23.3219", "timezone=GMT", "timeformat=unixtime",
                "start_date=2026-11-28", "end_date=2026-11-29", "hourly=" + OpenMeteoClient.HOURLY_VARIABLES));
    }

    @Test
    void refusedRequestIsAnErrorWithOpenMeteosReason() {
        status = 400;
        body = "{\"error\":true,\"reason\":\"Parameter 'start_date' is out of allowed range\"}";
        assertThatThrownBy(() -> client.fetchHourly(LocalDate.parse("2020-01-01"), LocalDate.parse("2020-01-01")))
                .isInstanceOf(HttpClientErrorException.class)
                .hasMessageContaining("out of allowed range");
    }

    @Test
    void answerWithoutHourlyDataIsAnError() {
        body = "{\"latitude\":42.73}";
        assertThatThrownBy(() -> client.fetchHourly(LocalDate.parse("2026-11-29"), LocalDate.parse("2026-11-29")))
                .hasMessageContaining("no hourly data");
    }
}
