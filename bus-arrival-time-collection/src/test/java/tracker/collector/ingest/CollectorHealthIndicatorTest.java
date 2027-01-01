package tracker.collector.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

import tracker.collector.TestClock;
import tracker.collector.gtfs.schedule.TestGtfsZip;
import tracker.collector.ingest.TimetableService.Snapshot;

class CollectorHealthIndicatorTest {

    private static final Instant START = Instant.parse("2026-11-27T08:00:00Z");
    private static final Snapshot SNAPSHOT = new Snapshot(TestGtfsZip.sofia()
            .file("routes.txt", "route_id,route_short_name,route_long_name,route_type\n")
            .file("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon\n")
            .file("feed_info.txt", "feed_publisher_name,feed_version\nЦГМ,1.2\n")
            .parse(), Map.of(), Map.of(), START);

    private final TestClock clock = new TestClock(START);
    private final ArrivalCollector collector = mock(ArrivalCollector.class);
    private final TimetableService timetable = mock(TimetableService.class);
    private final CollectorHealthIndicator indicator = new CollectorHealthIndicator(collector, timetable, clock);

    @BeforeEach
    void timetableLoaded() {
        when(timetable.current()).thenReturn(Optional.of(SNAPSHOT));
    }

    /** Collector state at {@code now}: last poll, feed time and last arrival given as seconds before now. */
    private void collectorState(Integer pollAgo, Integer feedAgo, Integer arrivalAgo, int tripsUnderWay, int failures) {
        Instant now = clock.instant();
        when(collector.status()).thenReturn(new ArrivalCollector.Status(START,
                pollAgo == null ? null : now.minusSeconds(pollAgo),
                feedAgo == null ? null : now.minusSeconds(feedAgo),
                arrivalAgo == null ? null : now.minusSeconds(arrivalAgo),
                tripsUnderWay, 600, failures, 0, 1000, 990, 995, 3, 0, 0, 7));
    }


    @Test
    void healthyCollectorIsUpWithDetails() {
        clock.advance(Duration.ofHours(1));
        collectorState(5, 8, 5, 600, 0);
        Health h = indicator.health();
        assertThat(h.getStatus()).isEqualTo(Status.UP);
        assertThat(h.getDetails())
                .containsEntry("timetableVersion", "1.2")
                .containsEntry("tripsUnderWay", 600)
                .containsEntry("arrivalsStoredSinceStart", 1000L)
                .containsEntry("withDelayPercent", 99.0)
                .containsEntry("arrivalsWaitingToBeSaved", 0)
                .containsKey("lastArrivalStoredAt");
    }

    @Test
    void problemsDuringStartupAreUnknownNotDown() {
        when(timetable.current()).thenReturn(Optional.empty());
        clock.advance(Duration.ofMinutes(1));
        collectorState(null, null, null, 0, 0);
        Health h = indicator.health();
        assertThat(h.getStatus()).isEqualTo(Status.UNKNOWN);
        assertThat(h.getDetails()).containsEntry("starting", "No timetable loaded");
    }

    @Test
    void noTimetableAfterStartupIsDown() {
        when(timetable.current()).thenReturn(Optional.empty());
        clock.advance(Duration.ofMinutes(6));
        collectorState(5, 8, null, 0, 0);
        assertDown("No timetable loaded");
    }

    @Test
    void failingPollsAreDown() {
        clock.advance(Duration.ofHours(1));
        collectorState(180, 190, 180, 600, 12);
        assertDown("No successful poll of the live feed for 3 min (12 failures in a row)");
    }

    @Test
    void neverPolledSuccessfullyIsDownOnceStartupIsOver() {
        clock.advance(Duration.ofMinutes(6));
        collectorState(null, null, null, 0, 24);
        assertDown("No successful poll of the live feed for 6 min (24 failures in a row)");
    }

    @Test
    void frozenFeedIsDown() {
        clock.advance(Duration.ofHours(1));
        collectorState(5, 360, 300, 600, 0);
        assertDown("The live feed has not been updated for 6 min");
    }

    @Test
    void busyCityWithoutStoredArrivalsIsDown() {
        clock.advance(Duration.ofHours(1));
        collectorState(5, 8, 11 * 60, 600, 0);
        assertDown("600 trips are under way but no arrivals were stored for 11 min");
    }

    @Test
    void busyCityAndNothingEverStoredIsDown() {
        clock.advance(Duration.ofMinutes(11));
        collectorState(5, 8, null, 400, 0);
        assertDown("400 trips are under way but no arrivals were stored for 11 min");
    }

    @Test
    void quietNightWithoutArrivalsIsUp() {
        clock.advance(Duration.ofHours(3));
        collectorState(5, 8, 2 * 3600, 6, 0); // only a few night-line trips out
        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
    }

    private void assertDown(String problem) {
        Health h = indicator.health();
        assertThat(h.getStatus()).isEqualTo(Status.DOWN);
        assertThat(h.getDetails()).containsEntry("problem", problem);
    }
}
