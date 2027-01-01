package tracker.backend.timetable;

import java.time.Instant;

/**
 * One trip reaching one stop, according to the timetable. The same trip id can run on several days, so there can
 * be more than one of these for a trip and stop.
 */
public record ScheduledArrival(String tripId, Line line, int direction, String headsign, String stopId, Instant time) {
}
