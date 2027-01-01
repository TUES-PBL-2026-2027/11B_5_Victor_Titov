package tracker.backend.gtfs;

import java.time.Instant;

/**
 * Where a vehicle is right now.
 *
 * @param vehicleId  fleet number with the type of transport, e.g. {@code A2013}, {@code TB2803}
 * @param nextStopId the stop it is heading to
 * @param reportedAt when the position was measured
 */
public record VehiclePosition(String vehicleId, String tripId, String routeId, double lat, double lon,
                              String nextStopId, Instant reportedAt) {
}
