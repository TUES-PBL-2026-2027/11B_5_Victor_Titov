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
    void finishedTripCountsItsDueTerminusButNotStopsStillAhead() {
        feed(0, Map.of("DONE", "TB2803"), trip("DONE", "LAST", 10), trip("GONE", "S1", 600, "S2", 900));
        assertThat(feed(15)).isEmpty(); // missing once: could be a glitch
        // missing twice: finished; the terminus time is kept within the window it disappeared in (0..15)
        assertThat(feed(30)).containsExactly(new DetectedArrival("DONE", "A94", "LAST", "TB2803", at(10)));
        assertThat(detector.trackedTrips()).isZero();
    }

    @Test
    void tripMissingFromOneFeedIsNotFinished() {
        feed(0, trip("T1", "S1", 10, "LAST", 40));
        assertThat(feed(15)).isEmpty();
        // back again: S1 dropped while it was gone, LAST is still ahead
        assertThat(feed(30, trip("T1", "LAST", 40))).containsExactly(new DetectedArrival("T1", "A94", "S1", null, at(10)));
        assertThat(feed(45, trip("T1", "LAST", 50))).isEmpty();
    }

    @Test
    void stopThatReappearsAndDropsOutAgainIsOnlyCountedOnce() {
        // seen on the real feed: the stop drops out, comes back about a minute later, then drops out again
        feed(0, trip("T1", "S1", 10, "S2", 300));
        assertThat(feed(15, trip("T1", "S2", 300))).extracting(DetectedArrival::stopId).containsExactly("S1");
        assertThat(feed(30, trip("T1", "S1", 40, "S2", 300))).isEmpty();
        assertThat(feed(45, trip("T1", "S2", 300))).isEmpty();
        assertThat(detector.repeatsIgnored()).isEqualTo(1);
        // the trip's other stops are still detected
        assertThat(feed(310)).isEmpty();
        assertThat(feed(325)).extracting(DetectedArrival::stopId).containsExactly("S2");
    }

    @Test
    void tripThatComesBackAfterLookingFinishedDoesNotRepeatItsStops() {
        feed(0, trip("T1", "S1", 10, "S2", 50, "S3", 600));
        assertThat(feed(15, trip("T1", "S2", 50, "S3", 600))).extracting(DetectedArrival::stopId).containsExactly("S1");
        assertThat(feed(30)).isEmpty();
        // missing twice: finished, and S2 was due
        assertThat(feed(45)).extracting(DetectedArrival::stopId).containsExactly("S2");
        assertThat(detector.trackedTrips()).isZero();
        // back again, still listing S2: tracked afresh, but S2 was already reached
        assertThat(feed(60, trip("T1", "S2", 65, "S3", 600))).isEmpty();
        assertThat(feed(75, trip("T1", "S3", 600))).isEmpty();
        assertThat(detector.repeatsIgnored()).isEqualTo(1);
    }

    @Test
    void reachedStopsAreRememberedAcrossATrackingRestart() {
        feed(0, trip("T1", "S1", 10, "S2", 300));
        assertThat(feed(15, trip("T1", "S2", 300))).extracting(DetectedArrival::stopId).containsExactly("S1");
        feed(-120, trip("T1", "S1", -100, "S2", 300)); // clock jumped back: restart, S1 listed again
        assertThat(feed(-105, trip("T1", "S2", 300))).isEmpty();
        assertThat(detector.repeatsIgnored()).isEqualTo(1);
    }

    @Test
    void sameTripIdTheNextDayIsCountedAgain() {
        int day = 24 * 3600;
        feed(0, trip("T1", "S1", 10, "S2", 100));
        assertThat(feed(15, trip("T1", "S2", 100))).extracting(DetectedArrival::stopId).containsExactly("S1");
        feed(30);
        assertThat(feed(45)).extracting(DetectedArrival::stopId).containsExactly("S2");
        // trip ids repeat daily; by then the memory has expired
        feed(day, trip("T1", "S1", day + 10, "S2", day + 100));
        assertThat(feed(day + 15, trip("T1", "S2", day + 100))).extracting(DetectedArrival::stopId).containsExactly("S1");
        assertThat(detector.repeatsIgnored()).isZero();
    }

    @Test
    void skippedStopIsNotAnArrival() {
        feed(0, trip("T1", "S1", 10, "S2", 20, "S3", 300));
        var skipS1 = new TripPrediction("T1", "A94", null, List.of(
                new StopPrediction("S1", at(10), StopPrediction.Status.SKIPPED),
                new StopPrediction("S2", at(20)), new StopPrediction("S3", at(300))));
        assertThat(feed(15, skipS1)).isEmpty();
        assertThat(feed(30, trip("T1", "S3", 300))).extracting(DetectedArrival::stopId).containsExactly("S2");
    }

    @Test
    void canceledTripRecordsNothing() {
        feed(0, trip("T1", "S1", 10, "S2", 20));
        var canceled = new TripPrediction("T1", "A94", null, List.of(), true);
        assertThat(feed(15, canceled)).isEmpty();
        assertThat(feed(30)).isEmpty();
        assertThat(feed(45)).isEmpty();
        assertThat(detector.trackedTrips()).isZero();
    }

    @Test
    void stopWithoutANewPredictionKeepsTheLastOne() {
        feed(0, trip("T1", "S1", 20, "S2", 100));
        var noData = new TripPrediction("T1", "A94", null, List.of(
                new StopPrediction("S1", null, StopPrediction.Status.NO_DATA), new StopPrediction("S2", at(100))));
        assertThat(feed(15, noData)).isEmpty();
        assertThat(feed(30, trip("T1", "S2", 100))).containsExactly(new DetectedArrival("T1", "A94", "S1", null, at(20)));
    }

    @Test
    void stopThatNeverHadAPredictionIsNotAnArrival() {
        var noData = new TripPrediction("T1", "A94", null, List.of(
                new StopPrediction("S1", null, StopPrediction.Status.NO_DATA), new StopPrediction("S2", at(100))));
        feed(0, noData);
        assertThat(feed(15, trip("T1", "S2", 100))).isEmpty();
    }

    @Test
    void feedTimeJumpingBackRestartsTrackingInsteadOfBlockingIt() {
        feed(3600, trip("T1", "S1", 3610, "S2", 3700)); // a bogus timestamp an hour ahead
        assertThat(feed(15, trip("T1", "S2", 100))).isEmpty(); // real time again: restart, no false arrivals
        assertThat(detector.isNew(new RealtimeFeed<>(at(30), List.of()))).isTrue();
        assertThat(feed(30, trip("T1", "S3", 200))).extracting(DetectedArrival::stopId).containsExactly("S2");
    }

    @Test
    void emptyAndDuplicatedTripIdsAreIgnored() {
        feed(0, trip("T1", "S1", 10, "S2", 100), trip("T1", "X", 5), trip("", "Y", 5));
        // the duplicate T1 entity would otherwise make S1/S2 and X look reached every feed
        assertThat(feed(15, trip("T1", "S2", 100), trip("T1", "X", 5), trip("", "Y", 5)))
                .extracting(DetectedArrival::stopId).containsExactly("S1");
        assertThat(feed(30, trip("T1", "S2", 100), trip("T1", "X", 5))).isEmpty();
    }

    @Test
    void feedListingFewOfTheTrackedTripsIsSkippedAsBroken() {
        TripPrediction[] all = new TripPrediction[60];
        for (int i = 0; i < all.length; i++) all[i] = trip("T" + i, "S1", 5, "LAST", 10);
        feed(0, all);
        TripPrediction[] few = java.util.Arrays.copyOf(all, 10);
        assertThat(feed(15, few)).isEmpty();
        assertThat(feed(30, few)).isEmpty(); // would otherwise "finish" 50 trips
        assertThat(detector.trackedTrips()).isEqualTo(60);
        assertThat(feed(45, all)).isEmpty();
    }

    @Test
    void persistentlySmallFeedIsEventuallyBelieved() {
        TripPrediction[] all = new TripPrediction[60];
        for (int i = 0; i < all.length; i++) all[i] = trip("T" + i, "S1", 500);
        feed(0, all);
        TripPrediction[] few = java.util.Arrays.copyOf(all, 10);
        for (int i = 1; i <= ArrivalDetector.MAX_BROKEN_FEEDS; i++) assertThat(feed(i * 15, few)).isEmpty();
        assertThat(detector.trackedTrips()).isEqualTo(60);
        feed((ArrivalDetector.MAX_BROKEN_FEEDS + 1) * 15, few);
        assertThat(detector.trackedTrips()).isEqualTo(10);
    }

    @Test
    void repeatedStopInATripOnlyGetsOneVisit() {
        feed(0, trip("T1", "S1", 10, "S2", 20, "S1", 300)); // loop route: S1 twice
        assertThat(feed(15, trip("T1", "S2", 20, "S1", 300))).isEmpty(); // known limitation, logged
        assertThat(feed(30, trip("T1", "S1", 300))).extracting(DetectedArrival::stopId).containsExactly("S2");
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
