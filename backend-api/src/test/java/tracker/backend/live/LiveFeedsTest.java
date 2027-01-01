package tracker.backend.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;

import tracker.backend.TestClock;
import tracker.backend.gtfs.GtfsClient;
import tracker.backend.gtfs.GtfsFeedException;
import tracker.backend.gtfs.RealtimeFeed;
import tracker.backend.gtfs.ServiceAlert;
import tracker.backend.gtfs.TripPrediction;
import tracker.backend.gtfs.VehiclePosition;
import tracker.backend.timetable.TimetableRepository;
import tracker.backend.timetable.TimetableService;

class LiveFeedsTest {

    private static final GtfsFeedException OUTAGE = new GtfsFeedException("outage");

    private final TestClock clock = new TestClock(Instant.parse("2027-01-04T08:00:00Z"));
    private final GtfsClient client = mock(GtfsClient.class);
    private final LiveProperties properties =
            new LiveProperties(true, Duration.ofSeconds(15), Duration.ofMinutes(1), Duration.ofMinutes(2));
    private final LiveFeeds feeds = new LiveFeeds(client, properties, clock);
    private final LiveHealthIndicator health = new LiveHealthIndicator(feeds, properties, clock);

    /** T1 is on the road. T2 has a prediction but no vehicle yet. */
    @BeforeEach
    void feedsWork() {
        when(client.fetchTripPredictions()).thenAnswer(c -> predictions(clock.instant(), "T1", "T2"));
        when(client.fetchVehiclePositions()).thenAnswer(c -> vehicles(clock.instant(), "T1"));
        when(client.fetchAlerts()).thenAnswer(c -> new RealtimeFeed<>(clock.instant(), List.of()));
    }

    private RealtimeFeed<TripPrediction> predictions(Instant updatedAt, String... tripIds) {
        return new RealtimeFeed<>(clock.instant(), Stream.of(tripIds)
                .map(id -> new TripPrediction(id, "A1", updatedAt, List.of(), false)).toList());
    }

    private RealtimeFeed<VehiclePosition> vehicles(Instant reportedAt, String... tripIds) {
        return new RealtimeFeed<>(clock.instant(), Stream.of(tripIds)
                .map(id -> new VehiclePosition("V" + id, id, "A1", 42.7, 23.3, "A0001", reportedAt)).toList());
    }

    private void poll() {
        feeds.pollTrips();
        feeds.pollAlerts();
    }

    @Test
    void onlyTripsWithAReportingVehicleAreLive() {
        poll();
        LiveData live = feeds.current();
        assertThat(live.predictions()).containsOnlyKeys("T1", "T2");
        assertThat(live.isLive("T1")).isTrue();
        assertThat(live.isLive("T2")).isFalse();
        assertThat(live.updatedAt()).isEqualTo(clock.instant());
    }

    @Test
    void outageKeepsTheLastDataForTwoMinutesAndThenRecovers() {
        poll();
        Instant lastGood = clock.instant();
        when(client.fetchTripPredictions()).thenThrow(OUTAGE);
        when(client.fetchVehiclePositions()).thenThrow(OUTAGE);

        clock.advance(Duration.ofMinutes(2));
        poll();
        assertThat(feeds.current().isLive("T1")).isTrue();
        assertThat(feeds.current().updatedAt()).isEqualTo(lastGood);
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);

        clock.advance(Duration.ofSeconds(1));
        assertThat(feeds.current().predictions()).isEmpty();
        assertThat(feeds.current().vehicles()).isEmpty();
        assertThat(feeds.current().updatedAt()).isNull();
        assertThat(health.health().getStatus()).isEqualTo(Status.DOWN);

        reset(client);
        feedsWork();
        poll();
        assertThat(feeds.current().isLive("T1")).isTrue();
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void oneBrokenFeedDoesNotStopTheOthers() {
        when(client.fetchTripPredictions()).thenThrow(OUTAGE);
        poll();
        assertThat(feeds.current().predictions()).isEmpty();
        assertThat(feeds.current().isLive("T1")).isTrue();
        verify(client).fetchAlerts();
    }

    @Test
    void feedThatAnswersWithOldDataIsNotLive() {
        Instant frozen = clock.instant();
        when(client.fetchTripPredictions()).thenAnswer(c -> predictions(frozen, "T1"));
        when(client.fetchVehiclePositions()).thenAnswer(c -> vehicles(frozen, "T1"));
        clock.advance(Duration.ofMinutes(3));
        poll();
        assertThat(feeds.current().predictions()).isEmpty();
        assertThat(feeds.current().vehicles()).isEmpty();
        assertThat(health.health().getDetails().get("problem")).asString().contains("stopped updating");
    }

    @Test
    void emptyFeedsAtNightAreNormal() {
        when(client.fetchTripPredictions()).thenAnswer(c -> predictions(clock.instant()));
        when(client.fetchVehiclePositions()).thenAnswer(c -> vehicles(clock.instant()));
        poll();
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void alertsSurviveAnOutageButOnlyActiveOnesAreGiven() {
        var now = new ServiceAlert("now", "DETOUR", List.of(), List.of("A1"), List.of(), Map.of(), Map.of());
        var endsSoon = new ServiceAlert("ends", "DETOUR", List.of(new ServiceAlert.ActivePeriod(null,
                clock.instant().plusSeconds(60))), List.of("A1"), List.of(), Map.of(), Map.of());
        when(client.fetchAlerts()).thenReturn(new RealtimeFeed<>(clock.instant(), List.of(now, endsSoon))).thenThrow(OUTAGE);
        poll();
        assertThat(feeds.current().alerts()).containsExactly(now, endsSoon);
        clock.advance(Duration.ofHours(1));
        poll();
        assertThat(feeds.current().alerts()).containsExactly(now);
    }

    @Test
    void manyUnknownTripsAskForANewTimetable() {
        var timetable = mock(TimetableRepository.class);
        var service = mock(TimetableService.class);
        var polling = new LivePolling(feeds, timetable, service, event -> { });

        polling.checkThatTheTimetableKnowsTheTrips(); // no live data yet
        poll();
        polling.checkThatTheTimetableKnowsTheTrips(); // all known
        verify(service, never()).checkSoon();

        when(timetable.countUnknownTrips(any())).thenReturn(1); // 1 of 2
        polling.checkThatTheTimetableKnowsTheTrips();
        verify(service).checkSoon();
    }
}
