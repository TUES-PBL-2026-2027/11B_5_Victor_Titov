package tracker.backend.timetable;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

/** Converts between real time and the timetable's service days. */
public final class ServiceDay {

    public static final ZoneId SOFIA = ZoneId.of("Europe/Sofia");

    private ServiceDay() {
    }

    /** What the timetable's times count from: noon minus 12 hours. That is midnight, except when the clocks change. */
    static Instant start(LocalDate day) {
        return day.atTime(LocalTime.NOON).atZone(SOFIA).toInstant().minus(Duration.ofHours(12));
    }

    /** The service day at this time. Trips after midnight belong to the day before, until 04:00. */
    public static LocalDate at(Instant time) {
        return time.atZone(SOFIA).minusHours(4).toLocalDate();
    }
}
