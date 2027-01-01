package tracker.collector.gtfs.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import org.junit.jupiter.api.Test;

class WeekendTimetableDaysTest {

    private static final DateTimeFormatter GTFS_DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final LocalDate FIRST = LocalDate.parse("2026-12-07"); // a Monday
    private static final LocalDate CHRISTMAS = LocalDate.parse("2026-12-25"); // a Friday, runs weekend services
    private static final LocalDate LAST = LocalDate.parse("2026-12-28");

    /**
     * Like Sofia: services have number ids and only calendar_dates.txt. WK runs on weekdays until
     * Christmas Eve, WE on weekends and Christmas, ALL every day (with the most trips, but it doesn't count).
     */
    private static final GtfsSchedule SCHEDULE = schedule();

    private static GtfsSchedule schedule() {
        var trips = new StringBuilder("trip_id,route_id,service_id\n");
        var stopTimes = new StringBuilder("trip_id,arrival_time,departure_time,stop_id,stop_sequence\n");
        addTrips(trips, stopTimes, "111", 10);
        addTrips(trips, stopTimes, "222", 6);
        addTrips(trips, stopTimes, "333", 40);
        var calendar = new StringBuilder("service_id,date,exception_type\n");
        for (LocalDate d = FIRST; !d.isAfter(LAST); d = d.plusDays(1)) {
            boolean weekend = d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY;
            boolean holiday = d.equals(CHRISTMAS);
            if (!weekend && !holiday && d.isBefore(CHRISTMAS)) calendar.append("111,").append(d.format(GTFS_DATE)).append(",1\n");
            if ((weekend || holiday) && !d.equals(LAST)) calendar.append("222,").append(d.format(GTFS_DATE)).append(",1\n");
            calendar.append("333,").append(d.format(GTFS_DATE)).append(",1\n");
        }
        return TestGtfsZip.sofia()
                .file("routes.txt", "route_id,route_short_name,route_long_name,route_type\nA4,11,,3\n")
                .file("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon\nA0328,0328,X,0,0\n")
                .file("trips.txt", trips.toString())
                .file("stop_times.txt", stopTimes.toString())
                .file("calendar_dates.txt", calendar.toString())
                .parse();
    }

    private static void addTrips(StringBuilder trips, StringBuilder stopTimes, String service, int count) {
        for (int i = 0; i < count; i++) {
            String trip = "T" + service + "-" + i;
            trips.append(trip).append(",A4,").append(service).append('\n');
            stopTimes.append(trip).append(",08:00:00,08:00:00,A0328,1\n");
        }
    }

    @Test
    void holidaysRunningWeekendServicesCountAsWeekendDays() {
        Map<LocalDate, Boolean> weekend = SCHEDULE.timetable().weekendTimetableDays(FIRST, LAST);

        assertThat(weekend).hasSize(22);
        assertThat(weekend.get(LocalDate.parse("2026-12-07"))).isFalse(); // Monday
        assertThat(weekend.get(LocalDate.parse("2026-12-12"))).isTrue();  // Saturday
        assertThat(weekend.get(LocalDate.parse("2026-12-13"))).isTrue();  // Sunday
        assertThat(weekend.get(LocalDate.parse("2026-12-24"))).isFalse(); // Christmas Eve, a normal Thursday here
        assertThat(weekend.get(CHRISTMAS)).isTrue();                      // Friday, but weekend services run
        assertThat(weekend.get(LocalDate.parse("2026-12-26"))).isTrue();  // Saturday
    }

    @Test
    void dayWithOnlyEveryDayServicesFallsBackToTheDayOfTheWeek() {
        Map<LocalDate, Boolean> weekend = SCHEDULE.timetable().weekendTimetableDays(FIRST, LAST);
        assertThat(weekend.get(LAST)).isFalse(); // Monday after the weekday service ended: only ALL runs
    }

    @Test
    void daysWithoutAnyServiceFollowTheDayOfTheWeek() {
        Map<LocalDate, Boolean> weekend = SCHEDULE.timetable()
                .weekendTimetableDays(LocalDate.parse("2027-03-05"), LocalDate.parse("2027-03-06"));
        assertThat(weekend).containsExactly(
                Map.entry(LocalDate.parse("2027-03-05"), false), Map.entry(LocalDate.parse("2027-03-06"), true));
    }
}
