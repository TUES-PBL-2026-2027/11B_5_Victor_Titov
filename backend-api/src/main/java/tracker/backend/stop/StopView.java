package tracker.backend.stop;

import java.time.Instant;
import java.util.List;

import tracker.backend.alert.AlertView;
import tracker.backend.arrival.Arrival;
import tracker.backend.timetable.Line;
import tracker.backend.timetable.Stop;

/**
 * The next arrivals at a stop.
 *
 * @param updatedAt when the live data was downloaded, or null if all times come from the timetable
 * @param lines     by soonest arrival
 * @param alerts    for the stop or any line that serves it
 */
public record StopView(Stop stop, Instant updatedAt, List<LineArrivals> lines, List<AlertView> alerts) {

    /** The next arrivals of a line in one direction, soonest first. */
    public record LineArrivals(Line line, int direction, List<Arrival> arrivals) {
    }
}
