package tracker.collector.arrival;

import java.time.OffsetDateTime;

/**
 * A vehicle of a line arriving at a stop.
 *
 * @param delaySeconds seconds late against the timetable (negative = early), or null if no timetable match
 * @param vehicleNo    fleet number without mode prefix (A2013 -> 2013), or null if unknown
 */
public record Arrival(short lineId, short stopCode, Short delaySeconds, Short vehicleNo, OffsetDateTime arrivedAt) {
}
