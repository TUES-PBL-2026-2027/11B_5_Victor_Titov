package tracker.backend.vehicle;

import java.time.Instant;

/**
 * A vehicle on the road, as sent to the web app.
 *
 * @param tripId       the same as in the arrivals of this vehicle
 * @param lat          as reported by its GPS, like lon
 * @param nextStopCode the stop it is heading to. Not among the stops of the line view if the vehicle is on a branch.
 * @param progress     how far it is from the previous stop (0) to the next one (1), or null if it is off its route
 * @param bearing      the direction it is facing, in degrees clockwise from north, or null if it is off its route
 * @param reportedAt   when the position was measured
 */
public record Vehicle(String vehicleId, String tripId, String routeId, int direction, String headsign, double lat, double lon,
                      String nextStopCode, Double progress, Integer bearing, Instant reportedAt) {
}
