package tracker.collector.weather;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class WeatherCollectorTest {

    private static final LocalDate TODAY = LocalDate.parse("2026-11-29");

    @Test
    void emptyTableStartsOnTheDayOfTheFirstArrival() {
        assertThat(WeatherCollector.startDate(Optional.empty(), Optional.of(Instant.parse("2026-11-28T13:56:00Z")), TODAY))
                .isEqualTo(LocalDate.parse("2026-11-28"));
    }

    @Test
    void afterThatTheLastDayIsFetchedAgainSoRevisedHoursAreUpdated() {
        assertThat(WeatherCollector.startDate(Optional.of(Instant.parse("2026-11-29T20:00:00Z")),
                Optional.of(Instant.parse("2026-11-28T13:56:00Z")), TODAY))
                .isEqualTo(LocalDate.parse("2026-11-28"));
        assertThat(WeatherCollector.startDate(Optional.of(Instant.parse("2026-11-30T03:00:00Z")),
                Optional.empty(), LocalDate.parse("2026-11-30")))
                .isEqualTo(LocalDate.parse("2026-11-29"));
    }

    @Test
    void aLongOutageIsFilledInOnlyAsFarBackAsOpenMeteoServes() {
        assertThat(WeatherCollector.startDate(Optional.of(Instant.parse("2026-01-01T00:00:00Z")), Optional.empty(), TODAY))
                .isEqualTo(TODAY.minusDays(WeatherCollector.MAX_DAYS_BACK));
    }

    @Test
    void noArrivalsAndNoWeatherYetStartsToday() {
        assertThat(WeatherCollector.startDate(Optional.empty(), Optional.empty(), TODAY)).isEqualTo(TODAY);
    }
}
