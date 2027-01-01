package tracker.backend.gtfs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.google.transit.realtime.GtfsRealtime;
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

class GtfsRealtimeParserTest {

    private static final long NOW = 1_798_800_000L;

    private static FeedMessage.Builder feed() {
        return FeedMessage.newBuilder().setHeader(FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(NOW));
    }

    private static TripDescriptor.Builder trip(String tripId) {
        return TripDescriptor.newBuilder().setTripId(tripId).setRouteId("A37");
    }

    private static StopTimeUpdate.Builder stop(String id) {
        return StopTimeUpdate.newBuilder().setStopId(id);
    }

    private static StopTimeEvent at(long time) {
        return StopTimeEvent.newBuilder().setTime(time).build();
    }

    private static Instant time(long epochSeconds) {
        return Instant.ofEpochSecond(epochSeconds);
    }

    @Test
    void predictionsKeepTheirStopsInOrder() {
        byte[] bytes = feed()
                .addEntity(FeedEntity.newBuilder().setId("1").setTripUpdate(TripUpdate.newBuilder()
                        .setTrip(trip("T1")).setTimestamp(NOW - 3)
                        .addStopTimeUpdate(stop("A1").setArrival(at(NOW + 60)))
                        .addStopTimeUpdate(stop("A2").setDeparture(at(NOW + 90)))
                        .addStopTimeUpdate(stop("A3"))
                        .addStopTimeUpdate(stop("A4").setArrival(at(NOW + 99))
                                .setScheduleRelationship(StopTimeUpdate.ScheduleRelationship.NO_DATA))
                        .addStopTimeUpdate(stop("A5").setScheduleRelationship(StopTimeUpdate.ScheduleRelationship.SKIPPED))))
                .addEntity(FeedEntity.newBuilder().setId("2").setIsDeleted(true)
                        .setTripUpdate(TripUpdate.newBuilder().setTrip(trip("T2"))))
                .build().toByteArray();

        assertThat(GtfsRealtimeParser.tripPredictions(bytes).entities()).singleElement().satisfies(t -> {
            assertThat(t.tripId()).isEqualTo("T1");
            assertThat(t.routeId()).isEqualTo("A37");
            assertThat(t.updatedAt()).isEqualTo(time(NOW - 3));
            assertThat(t.canceled()).isFalse();
            assertThat(t.stops()).containsExactly(
                    new StopPrediction("A1", time(NOW + 60), false),
                    new StopPrediction("A2", time(NOW + 90), false), // departure when there is no arrival
                    new StopPrediction("A3", null, false),
                    new StopPrediction("A4", null, false),
                    new StopPrediction("A5", null, true));
        });
    }

    @Test
    void canceledTripsAreMarkedAndMissingTimestampsUseTheFeeds() {
        byte[] bytes = feed().addEntity(FeedEntity.newBuilder().setId("1").setTripUpdate(TripUpdate.newBuilder()
                .setTrip(trip("T1").setScheduleRelationship(TripDescriptor.ScheduleRelationship.CANCELED)))).build().toByteArray();
        assertThat(GtfsRealtimeParser.tripPredictions(bytes).entities()).singleElement().satisfies(t -> {
            assertThat(t.canceled()).isTrue();
            assertThat(t.updatedAt()).isEqualTo(time(NOW));
        });
    }

    @Test
    void vehiclesNeedAPositionAndATrip() {
        var position = Position.newBuilder().setLatitude(42.7f).setLongitude(23.35f);
        byte[] bytes = feed()
                .addEntity(FeedEntity.newBuilder().setId("ok").setVehicle(GtfsRealtime.VehiclePosition.newBuilder()
                        .setTrip(trip("T1")).setVehicle(VehicleDescriptor.newBuilder().setId("A2013"))
                        .setPosition(position).setStopId("A1").setTimestamp(NOW - 2)))
                .addEntity(FeedEntity.newBuilder().setId("no-position").setVehicle(
                        GtfsRealtime.VehiclePosition.newBuilder().setTrip(trip("T2"))))
                .addEntity(FeedEntity.newBuilder().setId("no-trip").setVehicle(
                        GtfsRealtime.VehiclePosition.newBuilder().setPosition(position)))
                .build().toByteArray();

        assertThat(GtfsRealtimeParser.vehiclePositions(bytes).entities()).singleElement().satisfies(v -> {
            assertThat(v.vehicleId()).isEqualTo("A2013");
            assertThat(v.tripId()).isEqualTo("T1");
            assertThat(v.lat()).isCloseTo(42.7, within(1e-5));
            assertThat(v.lon()).isCloseTo(23.35, within(1e-5));
            assertThat(v.nextStopId()).isEqualTo("A1");
            assertThat(v.reportedAt()).isEqualTo(time(NOW - 2));
        });
    }

    @Test
    void alertsDropEmptyTextsAndKnowWhenTheyAreActive() {
        byte[] bytes = feed().addEntity(FeedEntity.newBuilder().setId("a1").setAlert(Alert.newBuilder()
                .setEffect(Alert.Effect.DETOUR)
                .addActivePeriod(TimeRange.newBuilder().setStart(NOW).setEnd(NOW + 100))
                .addActivePeriod(TimeRange.newBuilder().setStart(NOW + 200))
                .addInformedEntity(EntitySelector.newBuilder().setRouteId("M1"))
                .addInformedEntity(EntitySelector.newBuilder().setRouteId("M1").setStopId("M18"))
                .setHeaderText(text("Отклонение", " "))
                .setDescriptionText(text("<p>Текст</p>", "<p>Text</p>")))).build().toByteArray();

        assertThat(GtfsRealtimeParser.alerts(bytes).entities()).singleElement().satisfies(a -> {
            assertThat(a.effect()).isEqualTo("DETOUR");
            assertThat(a.routeIds()).containsExactly("M1");
            assertThat(a.stopIds()).containsExactly("M18");
            assertThat(a.title()).containsOnlyKeys("bg");
            assertThat(a.text()).containsOnly(entry("bg", "Текст"), entry("en", "Text"));
            assertThat(a.isActive(time(NOW - 1))).isFalse();
            assertThat(a.isActive(time(NOW))).isTrue();
            assertThat(a.isActive(time(NOW + 100))).isFalse();
            assertThat(a.isActive(time(NOW + 9999))).isTrue();
        });
    }

    private static TranslatedString text(String bg, String en) {
        return TranslatedString.newBuilder()
                .addTranslation(TranslatedString.Translation.newBuilder().setLanguage("bg").setText(bg))
                .addTranslation(TranslatedString.Translation.newBuilder().setLanguage("en").setText(en)).build();
    }

    @Test
    void unreadableFeedGivesAClearError() {
        assertThatThrownBy(() -> GtfsRealtimeParser.tripPredictions(new byte[] {(byte) 0xFF, 0x00, 0x13}))
                .isInstanceOf(GtfsFeedException.class).hasMessageContaining("trip-updates");
    }
}
