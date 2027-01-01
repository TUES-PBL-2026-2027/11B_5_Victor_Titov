package tracker.backend.arrival;

import java.time.Instant;

/**
 * A vehicle arriving at a stop, as sent to the web app.
 *
 * @param gtfsTime        Sofia's own prediction, or the timetable's time if there is none
 * @param trafficTime     our prediction with road traffic, or a copy of gtfsTime if there is none
 * @param trafficAdjusted whether trafficTime is a real traffic prediction
 * @param live            whether gtfsTime is based on a vehicle that is reporting its position
 */
public record Arrival(String tripId, String headsign, Instant gtfsTime, Instant trafficTime, boolean trafficAdjusted, boolean live) {
}
