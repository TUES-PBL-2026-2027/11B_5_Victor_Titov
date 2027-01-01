package tracker.collector.gtfs.schedule;

import java.time.LocalDate;

/** From feed_info.txt: which timetable version this is and the dates it covers. */
public record GtfsFeedInfo(String version, LocalDate startDate, LocalDate endDate) {
}
