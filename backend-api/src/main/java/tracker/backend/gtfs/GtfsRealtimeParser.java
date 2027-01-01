package tracker.backend.gtfs;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.transit.realtime.GtfsRealtime;
import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.TranslatedString;
import com.google.transit.realtime.GtfsRealtime.TripUpdate.StopTimeUpdate;
import com.google.transit.realtime.GtfsRealtime.TripUpdate.StopTimeUpdate.ScheduleRelationship;

/** Turns GTFS-Realtime protobuf messages into this app's records. */
final class GtfsRealtimeParser {

    private GtfsRealtimeParser() {
    }

    static RealtimeFeed<TripPrediction> tripPredictions(byte[] protobuf) {
        return parse(protobuf, "trip-updates",
                (e, feedTime) -> e.hasTripUpdate() ? toPrediction(e.getTripUpdate(), feedTime) : null);
    }

    /** Vehicles on a trip; others are of no use to passengers. */
    static RealtimeFeed<VehiclePosition> vehiclePositions(byte[] protobuf) {
        return parse(protobuf, "vehicle-positions", (e, feedTime) -> e.hasVehicle() && e.getVehicle().hasPosition()
                && !e.getVehicle().getTrip().getTripId().isEmpty() ? toVehicle(e.getVehicle(), feedTime) : null);
    }

    static RealtimeFeed<ServiceAlert> alerts(byte[] protobuf) {
        return parse(protobuf, "alerts", (e, feedTime) -> e.hasAlert() ? toAlert(e.getId(), e.getAlert()) : null);
    }

    private static <T> RealtimeFeed<T> parse(byte[] protobuf, String feedName, BiFunction<FeedEntity, Instant, T> mapper) {
        FeedMessage feed;
        try {
            feed = FeedMessage.parseFrom(protobuf);
        } catch (InvalidProtocolBufferException e) {
            throw new GtfsFeedException("Could not read the " + feedName + " feed", e);
        }
        Instant feedTime = instant(feed.getHeader().getTimestamp());
        List<T> entities = new ArrayList<>(feed.getEntityCount());
        for (FeedEntity entity : feed.getEntityList()) {
            T mapped = entity.getIsDeleted() ? null : mapper.apply(entity, feedTime);
            if (mapped != null) entities.add(mapped);
        }
        return new RealtimeFeed<>(feedTime, List.copyOf(entities));
    }

    private static TripPrediction toPrediction(GtfsRealtime.TripUpdate update, Instant feedTime) {
        List<StopPrediction> stops = update.getStopTimeUpdateList().stream()
                .filter(s -> !s.getStopId().isEmpty())
                .map(s -> new StopPrediction(s.getStopId(), time(s),
                        s.getScheduleRelationship() == ScheduleRelationship.SKIPPED))
                .toList();
        // Compared by name: newer GTFS-Realtime versions add DELETED next to CANCELED
        String status = update.getTrip().getScheduleRelationship().name();
        return new TripPrediction(update.getTrip().getTripId(), update.getTrip().getRouteId(),
                update.getTimestamp() == 0 ? feedTime : instant(update.getTimestamp()), stops,
                status.equals("CANCELED") || status.equals("DELETED"));
    }

    private static Instant time(StopTimeUpdate stop) {
        if (stop.getScheduleRelationship() == ScheduleRelationship.NO_DATA) return null;
        Instant arrival = instant(stop.getArrival().getTime());
        return arrival != null ? arrival : instant(stop.getDeparture().getTime());
    }

    private static VehiclePosition toVehicle(GtfsRealtime.VehiclePosition v, Instant feedTime) {
        return new VehiclePosition(v.getVehicle().getId(), v.getTrip().getTripId(), v.getTrip().getRouteId(),
                v.getPosition().getLatitude(), v.getPosition().getLongitude(), v.getStopId(),
                v.getTimestamp() == 0 ? feedTime : instant(v.getTimestamp()));
    }

    private static ServiceAlert toAlert(String id, GtfsRealtime.Alert a) {
        return new ServiceAlert(id, a.getEffect().name(),
                a.getActivePeriodList().stream()
                        .map(p -> new ServiceAlert.ActivePeriod(instant(p.getStart()), instant(p.getEnd()))).toList(),
                a.getInformedEntityList().stream().map(i -> i.getRouteId()).filter(r -> !r.isEmpty()).distinct().toList(),
                a.getInformedEntityList().stream().map(i -> i.getStopId()).filter(s -> !s.isEmpty()).distinct().toList(),
                translations(a.getHeaderText()), translations(a.getDescriptionText()));
    }

    private static Map<String, String> translations(TranslatedString text) {
        Map<String, String> byLanguage = new HashMap<>();
        for (var t : text.getTranslationList()) {
            String plain = PlainText.fromHtml(t.getText());
            if (!plain.isEmpty()) byLanguage.put(t.getLanguage(), plain);
        }
        return Map.copyOf(byLanguage);
    }

    /** Seconds since 1970; 0 means "not set". */
    private static Instant instant(long epochSeconds) {
        return epochSeconds == 0 ? null : Instant.ofEpochSecond(epochSeconds);
    }
}
