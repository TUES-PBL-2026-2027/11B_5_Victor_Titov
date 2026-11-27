package tracker.collector.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tracker.collector.arrival.Arrival;
import tracker.collector.gtfs.schedule.GtfsSchedule;
import tracker.collector.gtfs.schedule.TestGtfsZip;
import tracker.collector.ingest.ArrivalDetector.DetectedArrival;
import tracker.collector.ingest.TimetableService.Snapshot;

class ArrivalCollectorTest {

    // Trip T of route A4 is timetabled at stop A0328 at 18:00 Sofia time (16:00 UTC) on 2026-11-27
    private static final GtfsSchedule SCHEDULE = TestGtfsZip.sofia()
            .file("routes.txt", "route_id,route_short_name,route_long_name,route_type\nA4,11,,3\nM1,M1,,1\n")
            .file("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon\nA0328,0328,X,0,0\nM18,18,Y,0,0\n")
            .file("trips.txt", "trip_id,route_id,service_id\nT,A4,S\n")
            .file("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nT,18:00:00,18:00:00,A0328,1\n")
            .file("calendar_dates.txt", "service_id,date,exception_type\nS,20261127,1\n")
            .parse();
    private static final Snapshot SNAPSHOT = new Snapshot(SCHEDULE, Map.of("A4", (short) 7),
            Map.of("A0328", (short) 328), Instant.now());

    @Test
    void addsLineStopDelayAndVehicle() {
        Instant arrived = Instant.parse("2026-11-27T16:04:30Z");
        Arrival a = ArrivalCollector.toArrival(new DetectedArrival("T", "A4", "A0328", "A2013", arrived), SNAPSHOT);
        assertThat(a).isEqualTo(new Arrival((short) 7, (short) 328, (short) 270, (short) 2013,
                OffsetDateTime.ofInstant(arrived, ZoneOffset.UTC)));
    }

    @Test
    void earlyArrivalHasNegativeDelayAndUnknownTripHasNone() {
        Instant early = Instant.parse("2026-11-27T15:59:10Z");
        assertThat(ArrivalCollector.toArrival(new DetectedArrival("T", "A4", "A0328", null, early), SNAPSHOT))
                .satisfies(a -> {
                    assertThat(a.delaySeconds()).isEqualTo((short) -50);
                    assertThat(a.vehicleNo()).isNull();
                });
        assertThat(ArrivalCollector.toArrival(new DetectedArrival("UNKNOWN", "A4", "A0328", "A1", early), SNAPSHOT).delaySeconds())
                .isNull();
    }

    @Test
    void metroAndUnknownStopsAreSkipped() {
        Instant t = Instant.parse("2026-11-27T16:00:00Z");
        assertThat(ArrivalCollector.toArrival(new DetectedArrival("X", "M1", "M18", null, t), SNAPSHOT)).isNull();
        assertThat(ArrivalCollector.toArrival(new DetectedArrival("T", "A4", "A9999", null, t), SNAPSHOT)).isNull();
    }

    @Test
    void vehicleNumbers() {
        assertThat(ArrivalCollector.vehicleNumber("A2013")).isEqualTo((short) 2013);
        assertThat(ArrivalCollector.vehicleNumber("TB5042")).isEqualTo((short) 5042);
        assertThat(ArrivalCollector.vehicleNumber("TM504")).isEqualTo((short) 504);
        assertThat(ArrivalCollector.vehicleNumber("A99999")).isNull();
        assertThat(ArrivalCollector.vehicleNumber("bus-7")).isNull();
        assertThat(ArrivalCollector.vehicleNumber(null)).isNull();
    }
}
