package tracker.backend.arrival;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tracker.backend.arrival.ArrivalCalculator.Upcoming;
import tracker.backend.gtfs.StopPrediction;
import tracker.backend.gtfs.TripPrediction;
import tracker.backend.gtfs.VehiclePosition;
import tracker.backend.live.LiveData;
import tracker.backend.timetable.Line;
import tracker.backend.timetable.ScheduledArrival;
import tracker.backend.timetable.TimetableRepository;
import tracker.backend.timetable.TimetableRepository.StopTime;
import tracker.backend.timetable.TransportType;

/** Trip T goes BEFORE (9:55) - S (10:00) - AFTER (10:05) according to the timetable. */
class ArrivalCalculatorTest {

    private static final Instant TEN = Instant.parse("2027-01-04T10:00:00Z");
    private static final Instant NOW = TEN.minusSeconds(600);
    private static final LiveData NOTHING_LIVE = live(null, false);

    private final TimetableRepository timetable = mock(TimetableRepository.class);
    private final ArrivalCalculator calculator = new ArrivalCalculator(new NoTrafficPredictor(), timetable);

    @BeforeEach
    void timetableOfTheTrip() {
        when(timetable.stopTimes(Set.of("T"))).thenReturn(Map.of("T", Map.of(
                "BEFORE", new StopTime(1, 9 * 3600 + 55 * 60), "S", new StopTime(2, 10 * 3600), "AFTER", new StopTime(3, 10 * 3600 + 5 * 60))));
    }

    private static ScheduledArrival scheduled(String tripId, Instant time) {
        return new ScheduledArrival(tripId, new Line("A1", "11", TransportType.BUS, null), 0, "Изток", "S", time);
    }

    private static TripPrediction prediction(StopPrediction... stops) {
        return new TripPrediction("T", "A1", NOW, List.of(stops), false);
    }

    private static StopPrediction at(String stopId, Instant time) {
        return new StopPrediction(stopId, time, false);
    }

    private static LiveData live(TripPrediction prediction, boolean vehicle) {
        return live(prediction, vehicle ? "S" : null);
    }

    /** With a vehicle heading to this stop, or without a vehicle. */
    private static LiveData live(TripPrediction prediction, String nextStopId) {
        return new LiveData(prediction == null ? Map.of() : Map.of("T", prediction),
                nextStopId != null ? Map.of("T", new VehiclePosition("V", "T", "A1", 42.7, 23.3, nextStopId, NOW)) : Map.of(),
                List.of(), NOW);
    }

    private List<Arrival> arrivals(LiveData live, Instant now, ScheduledArrival... scheduled) {
        return calculator.upcoming(List.of(scheduled), live, now).stream().map(Upcoming::arrival).toList();
    }

    private List<Arrival> arrivals(LiveData live) {
        return arrivals(live, NOW, scheduled("T", TEN));
    }

    private static Arrival arrival(Instant time, boolean live) {
        return new Arrival("T", "Изток", time, time, false, live);
    }

    @Test
    void withoutLiveDataTheTimetableCounts() {
        assertThat(arrivals(NOTHING_LIVE)).containsExactly(arrival(TEN, false));
        assertThat(arrivals(NOTHING_LIVE, TEN, scheduled("T", TEN))).hasSize(1);
        assertThat(arrivals(NOTHING_LIVE, TEN.plusSeconds(1), scheduled("T", TEN))).isEmpty();
    }

    @Test
    void reportingVehicleIsLiveEvenWhenExactlyOnTime() {
        assertThat(arrivals(live(prediction(at("S", TEN.plusSeconds(240))), true))).containsExactly(arrival(TEN.plusSeconds(240), true));
        assertThat(arrivals(live(prediction(at("S", TEN)), true))).containsExactly(arrival(TEN, true));
    }

    @Test
    void predictionWithoutAVehicleIsUsedButNotLive() {
        assertThat(arrivals(live(prediction(at("S", TEN.plusSeconds(60))), false))).containsExactly(arrival(TEN.plusSeconds(60), false));
    }

    @Test
    void vehicleWithoutAPredictionIsLive() { // seen at the start of trips
        assertThat(arrivals(live(null, "BEFORE"))).containsExactly(arrival(TEN, true));
        assertThat(arrivals(live(null, "BEFORE"), TEN.minusSeconds(120), scheduled("T", TEN))).containsExactly(arrival(TEN.plusSeconds(180), true));
        assertThat(arrivals(live(null, "AFTER"))).isEmpty();
        Instant tomorrow = TEN.plus(Duration.ofDays(1));
        assertThat(arrivals(live(null, "BEFORE"), NOW, scheduled("T", tomorrow))).containsExactly(arrival(tomorrow, false));
    }

    @Test
    void vehicleWaitingAtItsFirstStopIsShownUntilItDeparts() {
        when(timetable.stopTimes(Set.of("T"))).thenReturn(Map.of("T", Map.of(
                "S", new StopTime(1, 10 * 3600), "AFTER", new StopTime(2, 10 * 3600 + 5 * 60))));
        LiveData waiting = live(prediction(at("AFTER", TEN.plusSeconds(300))), "AFTER");
        assertThat(arrivals(waiting)).containsExactly(arrival(TEN, true));
        assertThat(arrivals(waiting, TEN.plusSeconds(1), scheduled("T", TEN))).isEmpty();
    }

    @Test
    void lateVehicleIsStillComing() {
        Instant later = TEN.plus(Duration.ofMinutes(30));
        assertThat(arrivals(live(prediction(at("S", later.plusSeconds(60))), true), later, scheduled("T", TEN)))
                .containsExactly(arrival(later.plusSeconds(60), true));
    }

    @Test
    void vehicleThatPassedEarlyIsGone() {
        assertThat(arrivals(live(prediction(at("AFTER", TEN.minusSeconds(60))), "AFTER"))).isEmpty();
    }

    @Test
    void overdueVehicleIsShownForAMinute() {
        LiveData live = live(prediction(at("S", TEN)), true);
        assertThat(arrivals(live, TEN.plusSeconds(60), scheduled("T", TEN))).hasSize(1);
        assertThat(arrivals(live, TEN.plusSeconds(61), scheduled("T", TEN))).isEmpty();
    }

    @Test
    void canceledTripsAndSkippedStopsAreLeftOut() {
        assertThat(arrivals(live(new TripPrediction("T", "A1", NOW, List.of(at("S", TEN)), true), false))).isEmpty();
        assertThat(arrivals(live(prediction(at("OTHER", NOW), new StopPrediction("S", null, true)), true))).isEmpty();
    }

    @Test
    void stopListedWithoutATimeUsesTheTimetable() {
        assertThat(arrivals(live(prediction(at("OTHER", NOW), at("S", null)), true))).containsExactly(arrival(TEN, false));
    }

    @Test
    void lastStopsThatSofiaLeavesOutGetTheDelayAtTheStopBefore() { // seen on bus 81
        Instant fourMinutesLate = TEN.minusSeconds(300 - 240);
        assertThat(arrivals(live(prediction(at("BEFORE", fourMinutesLate)), true))).containsExactly(arrival(TEN.plusSeconds(240), true));
        assertThat(arrivals(live(prediction(at("BEFORE", fourMinutesLate)), false))).containsExactly(arrival(TEN.plusSeconds(240), false));
    }

    @Test
    void stopsStillAheadOfTheVehicleStayWhenSofiaLeavesThemOut() { // bus 78: the feed alternates between two halves of the trip
        LiveData secondHalfOnly = live(prediction(at("AFTER", TEN.plusSeconds(300))), "BEFORE");
        assertThat(arrivals(secondHalfOnly)).containsExactly(arrival(TEN, true));
        // At 9:58 the vehicle still hasn't reached BEFORE, where it should have been at 9:55
        assertThat(arrivals(secondHalfOnly, TEN.minusSeconds(120), scheduled("T", TEN))).containsExactly(arrival(TEN.plusSeconds(180), true));
        // Not departed yet
        assertThat(arrivals(live(prediction(at("AFTER", TEN.plusSeconds(300))), false))).containsExactly(arrival(TEN, false));
    }

    @Test
    void predictionIsNotAppliedToTomorrowsRunOfTheSameTrip() {
        Instant tomorrow = TEN.plus(Duration.ofDays(1));
        assertThat(arrivals(live(prediction(at("S", TEN.plusSeconds(120))), true), NOW, scheduled("T", tomorrow), scheduled("T", TEN)))
                .containsExactly(arrival(TEN.plusSeconds(120), true), arrival(tomorrow, false));
        assertThat(arrivals(live(prediction(at("AFTER", TEN)), "AFTER"), NOW, scheduled("T", TEN), scheduled("T", tomorrow)))
                .containsExactly(arrival(tomorrow, false));
    }

    @Test
    void trafficPredictionIsReportedNextToTheGtfsTime() {
        var withTraffic = new ArrivalCalculator((arrival, gtfsTime) -> Optional.of(gtfsTime.plusSeconds(90)), timetable);
        assertThat(withTraffic.upcoming(List.of(scheduled("T", TEN)), NOTHING_LIVE, NOW)).extracting(Upcoming::arrival)
                .containsExactly(new Arrival("T", "Изток", TEN, TEN.plusSeconds(90), true, false));
    }
}
