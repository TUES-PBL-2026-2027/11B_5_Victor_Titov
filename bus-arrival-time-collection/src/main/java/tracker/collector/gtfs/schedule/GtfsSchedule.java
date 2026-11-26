package tracker.collector.gtfs.schedule;

import java.util.List;

/** The parts of the static GTFS feed this app uses. */
public record GtfsSchedule(GtfsFeedInfo feedInfo, List<GtfsRoute> routes, List<GtfsStop> stops) {
}
