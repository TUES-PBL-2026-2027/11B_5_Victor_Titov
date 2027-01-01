package tracker.collector.gtfs.realtime;

import java.time.Instant;
import java.util.List;

/**
 * Predicted arrivals for one trip. Only stops the vehicle has not reached yet are listed:
 * a stop disappears from {@link #stops()} once the vehicle gets there.
 *
 * @param tripId    GTFS trip id, e.g. {@code A37-A1436-10-6-8383733991}
 * @param routeId   GTFS route id, e.g. {@code A37}; the prefix gives the mode (A bus, TB trolleybus, TM tram)
 * @param updatedAt when this prediction was made, or null if not given
 * @param stops     upcoming stops in travel order
 * @param canceled  the trip was cancelled or deleted; its stops will not be served
 */
public record TripPrediction(String tripId, String routeId, Instant updatedAt, List<StopPrediction> stops,
                             boolean canceled) {

    public TripPrediction(String tripId, String routeId, Instant updatedAt, List<StopPrediction> stops) {
        this(tripId, routeId, updatedAt, stops, false);
    }
}
