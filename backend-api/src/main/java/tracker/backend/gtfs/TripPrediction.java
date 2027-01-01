package tracker.backend.gtfs;

import java.time.Instant;
import java.util.List;

/**
 * Sofia's own prediction for one trip. Also sent for trips that haven't started, where it usually just
 * repeats the timetable: only trips with a {@link VehiclePosition} are really live.
 *
 * @param updatedAt when the prediction was made
 * @param stops     the stops still ahead, in order. A stop disappears once the vehicle reaches it.
 * @param canceled  the trip won't run
 */
public record TripPrediction(String tripId, String routeId, Instant updatedAt, List<StopPrediction> stops, boolean canceled) {
}
