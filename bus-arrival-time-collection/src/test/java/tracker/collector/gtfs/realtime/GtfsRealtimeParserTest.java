package tracker.collector.gtfs.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.google.transit.realtime.GtfsRealtime.Alert;
import com.google.transit.realtime.GtfsRealtime.EntitySelector;
import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.Position;
import com.google.transit.realtime.GtfsRealtime.TimeRange;
import com.google.transit.realtime.GtfsRealtime.TranslatedString;
import com.google.transit.realtime.GtfsRealtime.TripDescriptor;
import com.google.transit.realtime.GtfsRealtime.TripUpdate;
import com.google.transit.realtime.GtfsRealtime.TripUpdate.StopTimeEvent;
import com.google.transit.realtime.GtfsRealtime.TripUpdate.StopTimeUpdate;
import com.google.transit.realtime.GtfsRealtime.VehicleDescriptor;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition.CongestionLevel;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition.OccupancyStatus;

import tracker.collector.gtfs.GtfsFeedException;

class GtfsRealtimeParserTest {

    private static final long NOW = 1_795_681_989L;

    private static FeedMessage.Builder feed() {
        return FeedMessage.newBuilder().setHeader(FeedHeader.newBuilder()
                .setGtfsRealtimeVersion("2.0").setTimestamp(NOW));
    }

    private static TripDescriptor trip(String tripId, String routeId) {
        return TripDescriptor.newBuilder().setTripId(tripId).setRouteId(routeId).build();
    }

    @Test
    void tripUpdatesKeepStopOrderAndFallBackToDeparture() {
        byte[] bytes = feed()
                .addEntity(FeedEntity.newBuilder().setId("1").setTripUpdate(TripUpdate.newBuilder()
                        .setTrip(trip("A37-1", "A37"))
                        .setTimestamp(NOW - 3)
                        .addStopTimeUpdate(StopTimeUpdate.newBuilder().setStopId("A0338")
                                .setArrival(StopTimeEvent.newBuilder().setTime(NOW + 60)))
                        .addStopTimeUpdate(StopTimeUpdate.newBuilder().setStopId("A0339")
                                .setDeparture(StopTimeEvent.newBuilder().setTime(NOW + 150)))
                        .addStopTimeUpdate(StopTimeUpdate.newBuilder().setStopId("A0340")))) // no time: kept without one
                .addEntity(FeedEntity.newBuilder().setId("2").setIsDeleted(true).setTripUpdate(
                        TripUpdate.newBuilder().setTrip(trip("A37-2", "A37"))))
                .build().toByteArray();

        RealtimeFeed<TripPrediction> result = GtfsRealtimeParser.tripUpdates(bytes);

        assertThat(result.timestamp()).isEqualTo(Instant.ofEpochSecond(NOW));
        assertThat(result.entities()).singleElement().satisfies(t -> {
            assertThat(t.tripId()).isEqualTo("A37-1");
            assertThat(t.routeId()).isEqualTo("A37");
            assertThat(t.updatedAt()).isEqualTo(Instant.ofEpochSecond(NOW - 3));
            assertThat(t.stops()).containsExactly(
                    new StopPrediction("A0338", Instant.ofEpochSecond(NOW + 60)),
                    new StopPrediction("A0339", Instant.ofEpochSecond(NOW + 150)),
                    new StopPrediction("A0340", null));
            assertThat(t.canceled()).isFalse();
        });
    }

    @Test
    void vehiclePositions() {
        byte[] bytes = feed()
                .addEntity(FeedEntity.newBuilder().setId("v").setVehicle(
                        com.google.transit.realtime.GtfsRealtime.VehiclePosition.newBuilder()
                                .setTrip(trip("TB35-1", "TB35"))
                                .setVehicle(VehicleDescriptor.newBuilder().setId("TB5042"))
                                .setPosition(Position.newBuilder().setLatitude(42.7f).setLongitude(23.35f).setSpeed(20))
                                .setStopId("TB1845")
                                .setTimestamp(NOW - 2)
                                .setCongestionLevel(CongestionLevel.STOP_AND_GO)
                                .setOccupancyStatus(OccupancyStatus.FEW_SEATS_AVAILABLE)))
                .addEntity(FeedEntity.newBuilder().setId("no-position").setVehicle(
                        com.google.transit.realtime.GtfsRealtime.VehiclePosition.newBuilder()
                                .setVehicle(VehicleDescriptor.newBuilder().setId("A1"))))
                .build().toByteArray();

        assertThat(GtfsRealtimeParser.vehiclePositions(bytes).entities()).singleElement().satisfies(v -> {
            assertThat(v.vehicleId()).isEqualTo("TB5042");
            assertThat(v.tripId()).isEqualTo("TB35-1");
            assertThat(v.routeId()).isEqualTo("TB35");
            assertThat(v.latitude()).isCloseTo(42.7, org.assertj.core.data.Offset.offset(1e-5));
            assertThat(v.speed()).isEqualTo(20f);
            assertThat(v.nextStopId()).isEqualTo("TB1845");
            assertThat(v.timestamp()).isEqualTo(Instant.ofEpochSecond(NOW - 2));
            assertThat(v.congestionLevel()).isEqualTo(CongestionLevel.STOP_AND_GO);
            assertThat(v.occupancyStatus()).isEqualTo(OccupancyStatus.FEW_SEATS_AVAILABLE);
        });
    }

    @Test
    void alertsDropEmptyTranslationsAndHandleOpenEndedPeriods() {
        byte[] bytes = feed()
                .addEntity(FeedEntity.newBuilder().setId("a1").setAlert(Alert.newBuilder()
                        .setCause(Alert.Cause.MAINTENANCE)
                        .setEffect(Alert.Effect.DETOUR)
                        .addActivePeriod(TimeRange.newBuilder().setStart(NOW))
                        .addInformedEntity(EntitySelector.newBuilder().setRouteId("M1"))
                        .addInformedEntity(EntitySelector.newBuilder().setRouteId("M1").setStopId("M18"))
                        .setHeaderText(text("", ""))
                        .setDescriptionText(text("<p>Отклонение</p>", "<p>Detour</p>"))))
                .build().toByteArray();

        assertThat(GtfsRealtimeParser.alerts(bytes).entities()).singleElement().satisfies(a -> {
            assertThat(a.cause()).isEqualTo(Alert.Cause.MAINTENANCE);
            assertThat(a.effect()).isEqualTo(Alert.Effect.DETOUR);
            assertThat(a.activePeriods()).containsExactly(new ServiceAlert.ActivePeriod(Instant.ofEpochSecond(NOW), null));
            assertThat(a.routeIds()).containsExactly("M1");
            assertThat(a.stopIds()).containsExactly("M18");
            assertThat(a.header()).isEmpty();
            assertThat(a.description()).containsEntry("bg", "<p>Отклонение</p>").containsEntry("en", "<p>Detour</p>");
        });
    }

    @Test
    void invalidBytesGiveAClearError() {
        assertThatThrownBy(() -> GtfsRealtimeParser.tripUpdates(new byte[] {(byte) 0xFF, 0x00, 0x13}))
                .isInstanceOf(GtfsFeedException.class)
                .hasMessageContaining("trip-updates");
    }

    private static TranslatedString text(String bg, String en) {
        return TranslatedString.newBuilder()
                .addTranslation(TranslatedString.Translation.newBuilder().setLanguage("bg").setText(bg))
                .addTranslation(TranslatedString.Translation.newBuilder().setLanguage("en").setText(en))
                .build();
    }

    @Test
    void skippedNoDataAndCanceledAreReported() {
        byte[] bytes = feed()
                .addEntity(FeedEntity.newBuilder().setId("1").setTripUpdate(TripUpdate.newBuilder()
                        .setTrip(trip("A37-1", "A37"))
                        .addStopTimeUpdate(StopTimeUpdate.newBuilder().setStopId("A0338")
                                .setScheduleRelationship(StopTimeUpdate.ScheduleRelationship.SKIPPED)
                                .setArrival(StopTimeEvent.newBuilder().setTime(NOW + 60)))
                        .addStopTimeUpdate(StopTimeUpdate.newBuilder().setStopId("A0339")
                                .setScheduleRelationship(StopTimeUpdate.ScheduleRelationship.NO_DATA)
                                .setArrival(StopTimeEvent.newBuilder().setTime(NOW + 90)))))
                .addEntity(FeedEntity.newBuilder().setId("2").setTripUpdate(TripUpdate.newBuilder()
                        .setTrip(trip("A37-2", "A37").toBuilder()
                                .setScheduleRelationship(TripDescriptor.ScheduleRelationship.CANCELED))))
                .build().toByteArray();

        var trips = GtfsRealtimeParser.tripUpdates(bytes).entities();
        assertThat(trips.get(0).stops()).containsExactly(
                new StopPrediction("A0338", Instant.ofEpochSecond(NOW + 60), StopPrediction.Status.SKIPPED),
                new StopPrediction("A0339", null, StopPrediction.Status.NO_DATA));
        assertThat(trips.get(0).canceled()).isFalse();
        assertThat(trips.get(1).canceled()).isTrue();
    }
}
