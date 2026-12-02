package tracker.collector.weather;

import java.net.http.HttpClient;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Hourly weather from Open-Meteo's forecast API (free, no API key). Besides forecasts it serves
 * the past ~3 months, which is what is used here: the hours that have already happened.
 */
@Component
public class OpenMeteoClient {

    static final String HOURLY_VARIABLES = "temperature_2m,precipitation,snowfall,snow_depth,weather_code";

    private final RestClient http;
    private final WeatherProperties properties;

    public OpenMeteoClient(RestClient.Builder builder, WeatherProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        var requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());
        this.http = builder
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .defaultHeader("User-Agent", "bus-arrival-time-collection")
                .build();
        this.properties = properties;
    }

    /** Every hour of the given UTC days, {@code from} to {@code to} inclusive (future hours are forecasts). */
    public List<WeatherReading> fetchHourly(LocalDate from, LocalDate to) {
        Response response = http.get()
                .uri(uri -> uri.path("/forecast")
                        .queryParam("latitude", properties.latitude())
                        .queryParam("longitude", properties.longitude())
                        .queryParam("hourly", HOURLY_VARIABLES)
                        .queryParam("timezone", "GMT")
                        .queryParam("timeformat", "unixtime")
                        .queryParam("start_date", from)
                        .queryParam("end_date", to)
                        .build())
                .retrieve()
                .body(Response.class);
        if (response == null || response.hourly() == null || response.hourly().time() == null) {
            throw new IllegalStateException("Open-Meteo sent no hourly data");
        }
        return toReadings(response.hourly());
    }

    static List<WeatherReading> toReadings(Hourly h) {
        List<WeatherReading> readings = new ArrayList<>(h.time().size());
        for (int i = 0; i < h.time().size(); i++) {
            Long time = h.time().get(i);
            if (time == null) continue;
            // Open-Meteo labels an hour by its end: precipitation at 09:00 fell between 08:00 and 09:00
            Double snowDepthM = at(h.snowDepthM(), i);
            Double code = at(h.weatherCode(), i);
            readings.add(new WeatherReading(
                    Instant.ofEpochSecond(time),
                    at(h.temperatureC(), i),
                    at(h.precipitationMm(), i),
                    at(h.snowfallCm(), i),
                    snowDepthM == null ? null : (short) Math.round(snowDepthM * 100),
                    code == null ? null : (short) Math.round(code)));
        }
        return readings;
    }

    private static Double at(List<Double> values, int i) {
        return values == null || i >= values.size() ? null : values.get(i);
    }

    record Response(Hourly hourly) {
    }

    /** One list per variable, all in the same order as {@code time}; values can be null. */
    record Hourly(
            List<Long> time,
            @JsonProperty("temperature_2m") List<Double> temperatureC,
            @JsonProperty("precipitation") List<Double> precipitationMm,
            @JsonProperty("snowfall") List<Double> snowfallCm,
            @JsonProperty("snow_depth") List<Double> snowDepthM,
            @JsonProperty("weather_code") List<Double> weatherCode) {
    }
}
