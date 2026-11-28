package tracker.collector.gtfs.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

import tracker.collector.gtfs.GtfsFeedException;

class GtfsScheduleParserTest {

    private static final ZoneId SOFIA = ZoneId.of("Europe/Sofia");

    private static Instant sofia(int year, int month, int day, int hour, int minute) {
        return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, SOFIA).toInstant();
    }

    @Test
    void readsRoutesStopsAndFeedInfoAndSkipsOtherFiles() {
        GtfsSchedule schedule = TestGtfsZip.sofia()
                // with a byte-order mark and a quoted name containing a comma
                .file("routes.txt", "\uFEFFroute_id,agency_id,route_short_name,route_long_name,route_type,route_color\n"
                        + "A4,A,11,\"ОВЧА КУПЕЛ-2, ГЕО МИЛЕВ\",3,BE1E2D\n"
                        + "TB2,A,11,ПЛОЩАД НА АВИАЦИЯТА,11,27AAE1\n"
                        + "A240,A,6ТМ,ЗАМЕСТВАЩ,3,\n")
                .file("shapes.txt", "shape_id,shape_pt_lat\nx,42.0\n")
                .file("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon,location_type,parent_station\n"
                        + "A0328,0328,БУЛ. К. ВЕЛИЧКОВ,42.70669,23.29991,0,\n"
                        + "M18,18,МЛАДОСТ III,42.65,23.38,,MS18\n")
                .file("feed_info.txt", "feed_publisher_name,feed_start_date,feed_end_date,feed_version\n"
                        + "ЦГМ,20261126,20271126,1.2\n")
                .parse();

        assertThat(schedule.timezone()).isEqualTo(SOFIA);
        assertThat(schedule.routes()).containsExactly(
                new GtfsRoute("A4", "11", "ОВЧА КУПЕЛ-2, ГЕО МИЛЕВ", GtfsRoute.BUS, "BE1E2D"),
                new GtfsRoute("TB2", "11", "ПЛОЩАД НА АВИАЦИЯТА", GtfsRoute.TROLLEYBUS, "27AAE1"),
                new GtfsRoute("A240", "6ТМ", "ЗАМЕСТВАЩ", GtfsRoute.BUS, ""));
        assertThat(schedule.stops()).containsExactly(
                new GtfsStop("A0328", "0328", "БУЛ. К. ВЕЛИЧКОВ", 42.70669, 23.29991, 0, ""),
                new GtfsStop("M18", "18", "МЛАДОСТ III", 42.65, 23.38, 0, "MS18"));
        assertThat(schedule.feedInfo()).isEqualTo(
                new GtfsFeedInfo("1.2", LocalDate.of(2026, 11, 26), LocalDate.of(2027, 11, 26)));
        assertThat(schedule.timetable().tripCount()).isZero();
    }

    /** A night trip running on the service date 2026-11-25 only, from 23:50 to 01:10 the next morning. */
    private static TripTimetable nightTrip() {
        return TestGtfsZip.sofia()
                .file("routes.txt", "route_id,route_short_name,route_long_name,route_type\nA1,N1,,3\n")
                .file("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon\nA0001,0001,X,0,0\n")
                // stop_times listed before trips and out of stop_sequence order
                .file("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n"
                        + "N1-a,25:10:00,25:10:00,A0003,3\n"
                        + "N1-a,23:50:00,23:50:00,A0001,1\n"
                        + "N1-a,,24:30:00,A0002,2\n")
                .file("trips.txt", "trip_id,route_id,service_id\nN1-a,A1,S1\n")
                .file("calendar_dates.txt", "service_id,date,exception_type\nS1,20261125,1\n")
                .parse().timetable();
    }

    @Test
    void timesPastMidnightBelongToThePreviousServiceDate() {
        TripTimetable timetable = nightTrip();
        assertThat(timetable.tripCount()).isEqualTo(1);
        assertThat(timetable.scheduledArrival("N1-a", "A0001", sofia(2026, 11, 25, 23, 55)))
                .contains(sofia(2026, 11, 25, 23, 50));
        // 25:10 on the 25th is 01:10 on the 26th; looked up from the 26th it must still find it
        assertThat(timetable.scheduledArrival("N1-a", "A0003", sofia(2026, 11, 26, 1, 20)))
                .contains(sofia(2026, 11, 26, 1, 10));
        // blank arrival_time falls back to departure_time
        assertThat(timetable.scheduledArrival("N1-a", "A0002", sofia(2026, 11, 26, 0, 31)))
                .contains(sofia(2026, 11, 26, 0, 30));
    }

    @Test
    void unknownTripStopOrInactiveDateGivesNothing() {
        TripTimetable timetable = nightTrip();
        assertThat(timetable.scheduledArrival("other", "A0001", sofia(2026, 11, 25, 23, 50))).isEmpty();
        assertThat(timetable.scheduledArrival("N1-a", "A9999", sofia(2026, 11, 25, 23, 50))).isEmpty();
        assertThat(timetable.scheduledArrival("N1-a", "A0001", sofia(2026, 12, 3, 23, 50))).isEmpty();
    }

    @Test
    void picksTheNearestActiveServiceDateAndUsesWeeklyCalendars() {
        TripTimetable timetable = TestGtfsZip.sofia()
                .file("routes.txt", "route_id,route_short_name,route_long_name,route_type\nA1,94,,3\n")
                .file("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon\nA0001,0001,X,0,0\n")
                .file("trips.txt", "trip_id,route_id,service_id\nT,A1,WEEKDAYS\n")
                .file("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nT,8:05:00,8:05:00,A0001,1\n")
                .file("calendar.txt", "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\n"
                        + "WEEKDAYS,1,1,1,1,1,0,0,20260101,20271231\n")
                .file("calendar_dates.txt", "service_id,date,exception_type\nWEEKDAYS,20261127,2\n") // holiday Friday
                .parse().timetable();

        // Thursday 26th: a 20-minute-late arrival still matches the same day's 08:05
        assertThat(timetable.scheduledArrival("T", "A0001", sofia(2026, 11, 26, 8, 25))).contains(sofia(2026, 11, 26, 8, 5));
        // Friday 27th is removed, so the nearest is Thursday's
        assertThat(timetable.scheduledArrival("T", "A0001", sofia(2026, 11, 27, 8, 5))).contains(sofia(2026, 11, 26, 8, 5));
        // Saturday 28th: neither it nor its neighbours (holiday Friday, Sunday) run this trip
        assertThat(timetable.scheduledArrival("T", "A0001", sofia(2026, 11, 28, 8, 5))).isEmpty();
    }

    @Test
    void daylightSavingDaysKeepWallClockTimes() {
        // Clocks go back from 04:00 to 03:00 on 2026-10-25 and forward from 03:00 to 04:00 on 2027-03-28
        TripTimetable timetable = TestGtfsZip.sofia()
                .file("routes.txt", "route_id,route_short_name,route_long_name,route_type\nA1,94,,3\n")
                .file("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon\nA0001,0001,X,0,0\n")
                .file("trips.txt", "trip_id,route_id,service_id\nT,A1,S\n")
                .file("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nT,08:00:00,08:00:00,A0001,1\n")
                .file("calendar_dates.txt", "service_id,date,exception_type\nS,20261025,1\nS,20270328,1\n")
                .parse().timetable();
        assertThat(timetable.scheduledArrival("T", "A0001", sofia(2026, 10, 25, 8, 0))).contains(sofia(2026, 10, 25, 8, 0));
        assertThat(timetable.scheduledArrival("T", "A0001", sofia(2027, 3, 28, 8, 0))).contains(sofia(2027, 3, 28, 8, 0));
    }

    @Test
    void parsesGtfsTimes() {
        assertThat(GtfsScheduleParser.seconds("05:03:07")).isEqualTo(5 * 3600 + 3 * 60 + 7);
        assertThat(GtfsScheduleParser.seconds("5:03:07")).isEqualTo(5 * 3600 + 3 * 60 + 7);
        assertThat(GtfsScheduleParser.seconds("25:10:00")).isEqualTo(25 * 3600 + 10 * 60);
    }

    @Test
    void missingRequiredFilesAreErrors() {
        assertThatThrownBy(() -> TestGtfsZip.sofia().parse())
                .isInstanceOf(GtfsFeedException.class).hasMessageContaining("routes.txt");
        assertThatThrownBy(() -> new TestGtfsZip()
                .file("routes.txt", "route_id,route_short_name,route_long_name,route_type\n")
                .file("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon\n").parse())
                .isInstanceOf(GtfsFeedException.class).hasMessageContaining("agency_timezone");
    }

    @Test
    void blankCoordinatesOnStationNodesAreAllowed() {
        GtfsSchedule schedule = TestGtfsZip.sofia()
                .file("routes.txt", "route_id,route_short_name,route_long_name,route_type\n")
                .file("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon,location_type\n"
                        + "A0328,0328,X,42.7,23.3,0\nNODE1,,,,,3\nAREA1,,,,,4\n")
                .parse();
        assertThat(schedule.stops()).hasSize(3);
        assertThat(schedule.stops().get(1).latitude()).isNaN();
        assertThat(schedule.stops().get(2).longitude()).isNaN();
    }
}
