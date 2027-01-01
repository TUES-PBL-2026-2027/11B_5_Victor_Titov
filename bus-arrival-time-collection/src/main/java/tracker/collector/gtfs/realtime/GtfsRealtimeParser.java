package tracker.collector.gtfs.realtime;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.transit.realtime.GtfsRealtime;
import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.TranslatedString;
import com.google.transit.realtime.GtfsRealtime.TripUpdate.StopTimeEvent;

import tracker.collector.gtfs.GtfsFeedException;

/** Turns GTFS-Realtime protobuf messages into this app's records. */
public final class GtfsRealtimeParser {

    private GtfsRealtimeParser() {
    }

    public static RealtimeFeed<TripPrediction> tripUpdates(byte[] protobuf) {
        return parse(protobuf, "trip-updates", e -> e.hasTripUpdate() ? toPrediction(e.getTripUpdate()) : null);
    }

    public static RealtimeFeed<VehiclePosition> vehiclePositions(byte[] protobuf) {
        return parse(protobuf, "vehicle-positions",
                e -> e.hasVehicle() && e.getVehicle().hasPosition() ? toVehicle(e.getVehicle()) : null);
    }

    public static RealtimeFeed<ServiceAlert> alerts(byte[] protobuf) {
        return parse(protobuf, "alerts", e -> e.hasAlert() ? toAlert(e.getId(), e.getAlert()) : null);
    }

    private static <T> RealtimeFeed<T> parse(byte[] protobuf, String feedName, Function<FeedEntity, T> mapper) {
        FeedMessage feed;
        try {
            feed = FeedMessage.parseFrom(protobuf);
        } catch (InvalidProtocolBufferException e) {
            throw new GtfsFeedException("Could not read the " + feedName + " feed", e);
        }
        List<T> entities = new ArrayList<>(feed.getEntityCount());
        for (FeedEntity entity : feed.getEntityList()) {
            if (entity.getIsDeleted()) continue;
            T mapped = mapper.apply(entity);
            if (mapped != null) entities.add(mapped);
        }
        return new RealtimeFeed<>(instant(feed.getHeader().getTimestamp()), List.copyOf(entities));
    }

    private static TripPrediction toPrediction(GtfsRealtime.TripUpdate update) {
        List<StopPrediction> stops = new ArrayList<>(update.getStopTimeUpdateCount());
        for (var stu : update.getStopTimeUpdateList()) {
            if (stu.getStopId().isEmpty()) continue;
            StopPrediction.Status status = switch (stu.getScheduleRelationship()) {
                case SKIPPED -> StopPrediction.Status.SKIPPED;
                case NO_DATA -> StopPrediction.Status.NO_DATA;
                default -> StopPrediction.Status.SCHEDULED;
            };
            // Sofia always sends arrival == departure; fall back to departure in case arrival is missing.
            // Stops without an absolute time stay listed (with null), so they don't look "reached".
            Instant time = eventTime(stu.hasArrival() ? stu.getArrival() : null);
            if (time == null) time = eventTime(stu.hasDeparture() ? stu.getDeparture() : null);
            stops.add(new StopPrediction(stu.getStopId(), status == StopPrediction.Status.NO_DATA ? null : time, status));
        }
        // Compared by name: newer GTFS-RT versions add DELETED next to CANCELED
        String tripStatus = update.getTrip().getScheduleRelationship().name();
        boolean canceled = tripStatus.equals("CANCELED") || tripStatus.equals("DELETED");
        return new TripPrediction(update.getTrip().getTripId(), update.getTrip().getRouteId(),
                instant(update.getTimestamp()), List.copyOf(stops), canceled);
    }

    private static Instant eventTime(StopTimeEvent event) {
        return event != null && event.hasTime() ? instant(event.getTime()) : null;
    }

    private static VehiclePosition toVehicle(GtfsRealtime.VehiclePosition v) {
        return new VehiclePosition(
                v.getVehicle().getId(),
                v.getTrip().getTripId(),
                v.getTrip().getRouteId(),
                v.getPosition().getLatitude(),
                v.getPosition().getLongitude(),
                v.getPosition().getSpeed(),
                v.getStopId(),
                instant(v.getTimestamp()),
                v.getCongestionLevel(),
                v.getOccupancyStatus());
    }

    private static ServiceAlert toAlert(String id, GtfsRealtime.Alert a) {
        var periods = a.getActivePeriodList().stream()
                .map(p -> new ServiceAlert.ActivePeriod(instant(p.getStart()), instant(p.getEnd())))
                .toList();
        var routeIds = a.getInformedEntityList().stream()
                .filter(ie -> !ie.getRouteId().isEmpty()).map(ie -> ie.getRouteId()).distinct().toList();
        var stopIds = a.getInformedEntityList().stream()
                .filter(ie -> !ie.getStopId().isEmpty()).map(ie -> ie.getStopId()).distinct().toList();
        return new ServiceAlert(id, a.getCause(), a.getEffect(), periods, routeIds, stopIds,
                translations(a.getHeaderText()), translations(a.getDescriptionText()), translations(a.getUrl()));
    }

    private static Map<String, String> translations(TranslatedString text) {
        Map<String, String> byLanguage = new LinkedHashMap<>();
        for (var t : text.getTranslationList()) {
            if (!t.getText().isBlank()) byLanguage.put(t.getLanguage(), t.getText());
        }
        return Map.copyOf(byLanguage);
    }

    /** GTFS-Realtime times are seconds since the epoch; 0 means "not set". */
    private static Instant instant(long epochSeconds) {
        return epochSeconds == 0 ? null : Instant.ofEpochSecond(epochSeconds);
    }
}
