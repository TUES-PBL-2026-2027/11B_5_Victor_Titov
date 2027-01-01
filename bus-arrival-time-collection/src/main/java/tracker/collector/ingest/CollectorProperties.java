package tracker.collector.ingest;

import java.time.Duration;
import java.time.MonthDay;
import java.time.format.DateTimeParseException;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code collector.*} in application.yaml.
 *
 * @param electricBusRoutes  route ids the feed files as trolleybus but which run electric buses;
 *                           they are stored as {@code BUS}
 * @param maxPendingArrivals how many unsaved arrivals to keep for retrying while the database is down
 * @param summerTimetable    the dates the summer timetable runs, every year
 */
@ConfigurationProperties("collector")
public record CollectorProperties(
        boolean enabled,
        Duration pollInterval,
        Duration timetableRefreshInterval,
        Set<String> electricBusRoutes,
        int maxPendingArrivals,
        SummerTimetable summerTimetable) {

    public CollectorProperties {
        electricBusRoutes = electricBusRoutes == null ? Set.of() : Set.copyOf(electricBusRoutes);
        if (maxPendingArrivals <= 0) maxPendingArrivals = 100_000;
        if (summerTimetable == null) summerTimetable = new SummerTimetable(null, null);
    }

    /**
     * First and last day of the summer timetable as month-day ("07-01"), the same every year.
     * Sofia's timetable data doesn't mark it, so it is set here.
     */
    public record SummerTimetable(String from, String to) {

        public SummerTimetable {
            if (from == null) from = "07-01";
            if (to == null) to = "08-31";
            if (firstDay(from).isAfter(firstDay(to))) {
                throw new IllegalArgumentException("collector.summer-timetable: from " + from + " must not be after to " + to);
            }
        }

        public MonthDay fromDay() {
            return firstDay(from);
        }

        public MonthDay toDay() {
            return firstDay(to);
        }

        private static MonthDay firstDay(String monthDay) {
            try {
                return MonthDay.parse("--" + monthDay.trim());
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("collector.summer-timetable dates must look like 07-01, not '" + monthDay + "'");
            }
        }
    }
}
