package tracker.collector.gtfs.schedule;

import java.time.ZoneId;
import java.util.List;

/**
 * The parts of the static GTFS feed this app uses.
 *
 * @param timezone  the agency's time zone, which timetable times are in (Europe/Sofia)
 * @param timetable scheduled arrival times by trip
 */
public record GtfsSchedule(
        GtfsFeedInfo feedInfo,
        ZoneId timezone,
        List<GtfsRoute> routes,
        List<GtfsStop> stops,
        TripTimetable timetable) {
}
