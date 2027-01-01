package tracker.backend.timetable;

import static tracker.backend.gtfs.GtfsZip.required;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import tracker.backend.gtfs.GtfsFeedException;
import tracker.backend.gtfs.GtfsZip;

/** The dates each service runs. Sofia lists them all in calendar_dates.txt; weekly rules are supported in case that changes. */
final class ServiceDates {

    private ServiceDates() {
    }

    static Map<String, Set<LocalDate>> read(GtfsZip zip) {
        Map<String, Set<LocalDate>> dates = new HashMap<>();
        boolean weekly = zip.forEachRowIfPresent("calendar.txt", row -> {
            Set<LocalDate> service = dates.computeIfAbsent(required(row, "service_id"), s -> new TreeSet<>());
            LocalDate end = date(required(row, "end_date"));
            for (LocalDate d = date(required(row, "start_date")); !d.isAfter(end); d = d.plusDays(1)) {
                if (required(row, column(d.getDayOfWeek())).equals("1")) service.add(d);
            }
        });
        boolean listed = zip.forEachRowIfPresent("calendar_dates.txt", row -> {
            Set<LocalDate> service = dates.computeIfAbsent(required(row, "service_id"), s -> new TreeSet<>());
            LocalDate date = date(required(row, "date"));
            switch (required(row, "exception_type")) {
                case "1" -> service.add(date);
                case "2" -> service.remove(date);
                default -> throw new GtfsFeedException("Unknown exception_type in calendar_dates.txt: " + row.toMap());
            }
        });
        if (!weekly && !listed) {
            throw new GtfsFeedException("The timetable has neither calendar.txt nor calendar_dates.txt");
        }
        return dates;
    }

    private static String column(DayOfWeek day) {
        return day.name().toLowerCase();
    }

    private static LocalDate date(String yyyymmdd) {
        return LocalDate.parse(yyyymmdd, DateTimeFormatter.BASIC_ISO_DATE);
    }
}
