package tracker.backend.live;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import tracker.backend.gtfs.ServiceAlert;
import tracker.backend.gtfs.TripPrediction;
import tracker.backend.gtfs.VehiclePosition;

/**
 * What is known right now. Everything in it is recent enough to show; anything missing has to come from the timetable.
 *
 * @param predictions by trip id
 * @param vehicles    by trip id. A trip is live only if it is in here.
 * @param alerts      the ones active now
 * @param updatedAt   when predictions were last downloaded, or null if there are no recent ones
 */
public record LiveData(Map<String, TripPrediction> predictions, Map<String, VehiclePosition> vehicles,
                       List<ServiceAlert> alerts, Instant updatedAt) {

    public boolean isLive(String tripId) {
        return vehicles.containsKey(tripId);
    }
}
