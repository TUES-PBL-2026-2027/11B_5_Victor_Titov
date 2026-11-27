package tracker.collector.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;

import com.google.transit.realtime.GtfsRealtime.VehiclePosition.CongestionLevel;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition.OccupancyStatus;

import tracker.collector.arrival.Arrival;
import tracker.collector.arrival.ArrivalRepository;
import tracker.collector.gtfs.realtime.GtfsRealtimeClient;
import tracker.collector.gtfs.realtime.RealtimeFeed;
import tracker.collector.gtfs.realtime.StopPrediction;
import tracker.collector.gtfs.realtime.TripPrediction;
import tracker.collector.gtfs.realtime.VehiclePosition;
import tracker.collector.gtfs.schedule.TestGtfsZip;
import tracker.collector.ingest.TimetableService.Snapshot;

class ArrivalCollectorPollTest {

    // Trip T (route A4) is timetabled at A0328 at 18:00 and A2193 at 18:05 Sofia time (16:00/16:05 UTC)
    private static final Snapshot SNAPSHOT = new Snapshot(TestGtfsZip.sofia()
            .file("routes.txt", "route_id,route_short_name,route_long_name,route_type\nA4,11,,3\n")
            .file("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon\nA0328,0328,X,0,0\nA2193,2193,Y,0,0\n")
            .file("trips.txt", "trip_id,route_id,service_id\nT,A4,S\n")
            .file("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n"
                    + "T,18:00:00,18:00:00,A0328,1\nT,18:05:00,18:05:00,A2193,2\n")
            .file("calendar_dates.txt", "service_id,date,exception_type\nS,20261127,1\n")
            .parse(), Map.of("A4", (short) 7), Map.of("A0328", (short) 328, "A2193", (short) 2193), Instant.now());

    private final GtfsRealtimeClient realtime = mock(GtfsRealtimeClient.class);
    private final TimetableService timetable = mock(TimetableService.class);
    private final ArrivalRepository arrivals = mock(ArrivalRepository.class);
    private final List<Arrival> saved = new ArrayList<>();
    private final ArrivalCollector collector = new ArrivalCollector(realtime, timetable, arrivals,
            new CollectorProperties(true, Duration.ofSeconds(15), Duration.ofHours(6), Set.of()));

    @BeforeEach
    void setUp() {
        when(timetable.current()).thenReturn(Optional.of(SNAPSHOT));
        when(realtime.fetchVehiclePositions()).thenReturn(vehicles("T", "A2013"));
        org.mockito.Mockito.doAnswer(inv -> saved.addAll(inv.getArgument(0))).when(arrivals).saveAll(anyList());
    }

    private static Instant utc(String time) {
        return Instant.parse("2026-11-27T" + time + "Z");
    }

    private static RealtimeFeed<TripPrediction> trips(String feedTime, TripPrediction... trips) {
        return new RealtimeFeed<>(utc(feedTime), List.of(trips));
    }

    /** Trip T heading to A0328 (predicted 16:03:10) then A2193 (16:08:00). */
    private static TripPrediction tripBeforeFirstStop() {
        return new TripPrediction("T", "A4", null, List.of(
                new StopPrediction("A0328", utc("16:03:10")), new StopPrediction("A2193", utc("16:08:00"))));
    }

    private static TripPrediction tripAfterFirstStop() {
        return new TripPrediction("T", "A4", null, List.of(new StopPrediction("A2193", utc("16:08:00"))));
    }

    private static RealtimeFeed<VehiclePosition> vehicles(String tripId, String vehicleId) {
        return new RealtimeFeed<>(utc("16:03:00"), List.of(new VehiclePosition(vehicleId, tripId, "A4", 42.7, 23.3,
                20f, "A0328", utc("16:03:00"), CongestionLevel.RUNNING_SMOOTHLY, OccupancyStatus.EMPTY)));
    }

    @Test
    void storesArrivalWithDelayAndVehicle() {
        when(realtime.fetchTripUpdates()).thenReturn(
                trips("16:03:00", tripBeforeFirstStop()), trips("16:03:15", tripAfterFirstStop()));
        collector.poll();
        collector.poll();
        assertThat(saved).containsExactly(new Arrival((short) 7, (short) 328, (short) 190, (short) 2013,
                OffsetDateTime.of(2026, 11, 27, 16, 3, 10, 0, ZoneOffset.UTC)));
    }

    @Test
    void doesNothingUntilATimetableIsLoaded() {
        when(timetable.current()).thenReturn(Optional.empty());
        collector.poll();
        verifyNoInteractions(realtime, arrivals);
    }

    @Test
    void failedTripFetchIsSkippedAndCollectionContinues() {
        when(realtime.fetchTripUpdates())
                .thenReturn(trips("16:03:00", tripBeforeFirstStop()))
                .thenThrow(new ResourceAccessException("connection reset"))
                .thenReturn(trips("16:03:30", tripAfterFirstStop()));
        collector.poll();
        collector.poll(); // must not throw
        collector.poll();
        assertThat(saved).extracting(Arrival::stopCode).containsExactly((short) 328);
    }

    @Test
    void failedVehicleFetchStoresArrivalsWithoutVehicle() {
        when(realtime.fetchVehiclePositions()).thenThrow(new ResourceAccessException("timeout"));
        when(realtime.fetchTripUpdates()).thenReturn(
                trips("16:03:00", tripBeforeFirstStop()), trips("16:03:15", tripAfterFirstStop()));
        collector.poll();
        collector.poll();
        assertThat(saved).singleElement().satisfies(a -> {
            assertThat(a.vehicleNo()).isNull();
            assertThat(a.delaySeconds()).isEqualTo((short) 190);
        });
    }

    @Test
    void manyUnknownTripsRequestAnEarlyTimetableRefresh() {
        TripPrediction unknown = new TripPrediction("NEW-1", "A4", null, List.of());
        when(realtime.fetchTripUpdates()).thenReturn(trips("16:03:00", tripBeforeFirstStop(), unknown));
        collector.poll();
        verify(timetable).requestEarlyRefresh();
    }

    @Test
    void knownTripsDoNotRequestARefresh() {
        when(realtime.fetchTripUpdates()).thenReturn(trips("16:03:00", tripBeforeFirstStop()));
        collector.poll();
        verify(timetable, never()).requestEarlyRefresh();
    }
}
