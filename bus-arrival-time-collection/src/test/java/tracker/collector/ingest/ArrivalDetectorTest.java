package tracker.collector.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tracker.collector.gtfs.realtime.RealtimeFeed;
import tracker.collector.gtfs.realtime.StopPrediction;
import tracker.collector.gtfs.realtime.TripPrediction;
import tracker.collector.ingest.ArrivalDetector.DetectedArrival;

class ArrivalDetectorTest {

    private static final Instant T0 = Instant.parse("2026-11-27T16:00:00Z");
    private final ArrivalDetector detector = new ArrivalDetector();

    private static Instant at(int seconds) {
        return T0.plusSeconds(seconds);
    }

    /** A trip with stops given as alternating stop id and predicted second offset. */
    private static TripPrediction trip(String tripId, Object... stopsAndTimes) {
        StopPrediction[] stops = new StopPrediction[stopsAndTimes.length / 2];
        for (int i = 0; i < stops.length; i++) {
            stops[i] = new StopPrediction((String) stopsAndTimes[2 * i], at((Integer) stopsAndTimes[2 * i + 1]));
        }
        return new TripPrediction(tripId, "A94", null, Arrays.asList(stops));
    }

    private List<DetectedArrival> feed(int time, Map<String, String> vehicles, TripPrediction... trips) {
        return detector.process(new RealtimeFeed<>(at(time), List.of(trips)), vehicles);
    }

    private List<DetectedArrival> feed(int time, TripPrediction... trips) {
        return feed(time, Map.of(), trips);
    }

    @Test
    void firstFeedOnlyStartsTracking() {
        assertThat(feed(0, trip("T1", "S1", 10, "S2", 100))).isEmpty();
        assertThat(detector.trackedTrips()).isEqualTo(1);
    }

    @Test
    void stopThatDropsOutIsAnArrivalAtItsLastPredictedTime() {
        feed(0, Map.of("T1", "A2013"), trip("T1", "S1", 10, "S2", 100));
        assertThat(feed(15, trip("T1", "S1", 12, "S2", 101))).isEmpty();
        assertThat(feed(30, trip("T1", "S2", 102)))
                .containsExactly(new DetectedArrival("T1", "A94", "S1", "A2013", at(15)));  // 12 clamped to previous feed (15)
    }

    @Test
    void arrivalTimeStaysBetweenTheTwoFeeds() {
        feed(0, trip("T1", "S1", 5, "S2", 20, "S3", 300));
        // S1 predicted at 5 (inside 0..15), S2 predicted at 20 (after the feed time 15, clamped down)
        assertThat(feed(15, trip("T1", "S3", 300))).extracting(DetectedArrival::stopId, DetectedArrival::arrivedAt)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("S1", at(5)), org.assertj.core.groups.Tuple.tuple("S2", at(15)));
    }

    @Test
    void stopDroppedWhileStillFarAheadIsNotAnArrival() {
        // e.g. a detour removing a stop 10 minutes ahead
        feed(0, trip("T1", "S1", 30, "S2", 600, "S3", 900));
        assertThat(feed(15, trip("T1", "S1", 30, "S3", 900))).isEmpty();
    }

    @Test
    void finishedTripCountsItsDueTerminusButNotCancelledStops() {
        feed(0, Map.of("DONE", "TB2803"), trip("DONE", "LAST", 10), trip("CANCELLED", "S1", 600, "S2", 900));
        assertThat(feed(15))
                .containsExactly(new DetectedArrival("DONE", "A94", "LAST", "TB2803", at(10)));
        assertThat(detector.trackedTrips()).isZero();
    }

    @Test
    void repeatedOrOlderFeedIsIgnored() {
        feed(0, trip("T1", "S1", 10, "S2", 100));
        assertThat(feed(0, trip("T1", "S2", 100))).isEmpty();
        assertThat(feed(-15, trip("T1", "S2", 100))).isEmpty();
        // the stop is still detected once a genuinely newer feed arrives
        assertThat(feed(15, trip("T1", "S2", 100))).extracting(DetectedArrival::stopId).containsExactly("S1");
    }

    @Test
    void vehicleIsRememberedWhenMissingFromALaterVehicleFeed() {
        feed(0, Map.of("T1", "A2013"), trip("T1", "S1", 10, "S2", 100));
        assertThat(feed(15, Map.of(), trip("T1", "S2", 100)))
                .extracting(DetectedArrival::vehicleId).containsExactly("A2013");
    }

    @Test
    void newTripsAppearingLaterProduceNothing() {
        feed(0, trip("T1", "S1", 100));
        assertThat(feed(15, trip("T1", "S1", 100), trip("T2", "S5", 50, "S6", 120))).isEmpty();
        assertThat(detector.trackedTrips()).isEqualTo(2);
    }
}
