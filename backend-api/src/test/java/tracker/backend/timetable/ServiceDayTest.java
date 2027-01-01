package tracker.backend.timetable;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class ServiceDayTest {

    /** 08:00 in the timetable must be 08:00 on the clock, also on the days the clocks change (at 03:00 and 04:00). */
    @Test
    void timetableTimesMatchTheClockEvenWhenItChanges() {
        assertThat(eightOClock("2027-01-04")).isEqualTo("2027-01-04T06:00:00Z");
        assertThat(eightOClock("2027-03-28")).isEqualTo("2027-03-28T05:00:00Z");
        assertThat(eightOClock("2027-10-31")).isEqualTo("2027-10-31T06:00:00Z");
    }

    private static Instant eightOClock(String day) {
        return ServiceDay.start(LocalDate.parse(day)).plusSeconds(8 * 3600);
    }

    @Test
    void nightBelongsToTheDayBefore() {
        assertThat(ServiceDay.at(Instant.parse("2027-01-04T22:30:00Z"))).isEqualTo("2027-01-04"); // 00:30
        assertThat(ServiceDay.at(Instant.parse("2027-01-05T01:59:00Z"))).isEqualTo("2027-01-04"); // 03:59
        assertThat(ServiceDay.at(Instant.parse("2027-01-05T02:00:00Z"))).isEqualTo("2027-01-05"); // 04:00
    }
}
