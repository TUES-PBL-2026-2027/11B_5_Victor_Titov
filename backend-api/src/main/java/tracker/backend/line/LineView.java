package tracker.backend.line;

import java.time.Instant;
import java.util.List;

import tracker.backend.alert.AlertView;
import tracker.backend.arrival.Arrival;
import tracker.backend.timetable.Line;
import tracker.backend.timetable.Stop;

/**
 * A line in one direction.
 *
 * @param updatedAt  when the live data was downloaded, or null if all times come from the timetable
 * @param directions all directions of the line; circular lines have only one
 * @param stops      in travel order
 * @param vehicles   the vehicles on the road in this direction
 */
public record LineView(Line line, int direction, Instant updatedAt, List<Direction> directions, List<StopArrivals> stops,
                       List<Vehicle> vehicles, List<AlertView> alerts) {

    /** @param headsign the usual destination */
    public record Direction(int direction, String headsign) {
    }

    /** The line's next arrivals at one of its stops, soonest first. */
    public record StopArrivals(Stop stop, List<Arrival> arrivals) {
    }

    /**
     * @param tripId       the same as in the arrivals of this vehicle
     * @param nextStopCode the stop it is heading to. Not among the line's stops if the vehicle is on a branch.
     */
    public record Vehicle(String vehicleId, String tripId, String headsign, double lat, double lon, String nextStopCode,
                          Instant reportedAt) {
    }
}
