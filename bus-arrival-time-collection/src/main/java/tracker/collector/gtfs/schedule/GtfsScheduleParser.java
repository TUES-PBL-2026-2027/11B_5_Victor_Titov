package tracker.collector.gtfs.schedule;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;

import tracker.collector.gtfs.GtfsFeedException;

/**
 * Reads the static GTFS ZIP as a stream, keeping only the files this app needs.
 * Files can appear in any order; others (shapes.txt, transfers.txt, ...) are skipped.
 */
public final class GtfsScheduleParser {

    private static final CSVFormat CSV = CSVFormat.DEFAULT.builder()
            .setHeader()
            .setSkipHeaderRecord(true)
            .setIgnoreSurroundingSpaces(true)
            .get();
    private static final DateTimeFormatter GTFS_DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DayOfWeek[] WEEK = DayOfWeek.values();

    private GtfsScheduleParser() {
    }

    public static GtfsSchedule parse(InputStream zip) {
        var routes = new ArrayList<GtfsRoute>();
        var stops = new ArrayList<GtfsStop>();
        var trips = new TripTimetable.Builder();
        var calendar = new ServiceCalendar();
        GtfsFeedInfo[] feedInfo = {null};
        ZoneId[] timezone = {null};
        boolean sawRoutes = false, sawStops = false;
        try (var in = new ZipInputStream(zip, StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                switch (entry.getName()) {
                    case "agency.txt" -> forEach(in, r -> {
                        if (timezone[0] == null && !get(r, "agency_timezone").isEmpty()) {
                            timezone[0] = ZoneId.of(get(r, "agency_timezone"));
                        }
                    });
                    case "routes.txt" -> { sawRoutes = true; forEach(in, r -> routes.add(toRoute(r))); }
                    case "stops.txt" -> { sawStops = true; forEach(in, r -> stops.add(toStop(r))); }
                    case "feed_info.txt" -> forEach(in, r -> {
                        if (feedInfo[0] == null) feedInfo[0] = toFeedInfo(r);
                    });
                    case "trips.txt" -> forEach(in, r -> trips.addTrip(get(r, "trip_id"), get(r, "service_id")));
                    case "stop_times.txt" -> forEach(in, r -> {
                        // arrival_time may be blank on untimed stops; fall back to departure_time
                        String time = get(r, "arrival_time").isEmpty() ? get(r, "departure_time") : get(r, "arrival_time");
                        if (!time.isEmpty()) {
                            trips.addStopTime(get(r, "trip_id"), get(r, "stop_id"),
                                    Integer.parseInt(get(r, "stop_sequence")), seconds(time));
                        }
                    });
                    case "calendar.txt" -> forEach(in, r -> calendar.addWeeklyRule(get(r, "service_id"),
                            weekdays(r), date(get(r, "start_date")), date(get(r, "end_date"))));
                    case "calendar_dates.txt" -> forEach(in, r -> calendar.addException(get(r, "service_id"),
                            date(get(r, "date")), Integer.parseInt(get(r, "exception_type"))));
                    default -> { /* not needed */ }
                }
            }
        } catch (IOException | UncheckedIOException | IllegalArgumentException | DateTimeException e) {
            throw new GtfsFeedException("Could not read the static GTFS feed: " + e.getMessage(), e);
        }
        if (!sawRoutes || !sawStops) {
            throw new GtfsFeedException("Static GTFS feed is missing routes.txt or stops.txt");
        }
        if (timezone[0] == null) {
            throw new GtfsFeedException("Static GTFS feed has no agency_timezone in agency.txt");
        }
        return new GtfsSchedule(feedInfo[0], timezone[0], List.copyOf(routes), List.copyOf(stops),
                trips.build(calendar, timezone[0]));
    }

    private static void forEach(InputStream zipEntry, Consumer<CSVRecord> consumer) throws IOException {
        // Don't close this reader: that would close the whole ZIP stream
        Reader reader = skipByteOrderMark(new InputStreamReader(zipEntry, StandardCharsets.UTF_8));
        for (CSVRecord record : CSV.parse(reader)) {
            consumer.accept(record);
        }
    }

    private static Reader skipByteOrderMark(Reader reader) throws IOException {
        var pushback = new PushbackReader(reader, 1);
        int first = pushback.read();
        if (first != -1 && first != '\uFEFF') pushback.unread(first);
        return pushback;
    }

    private static GtfsRoute toRoute(CSVRecord r) {
        return new GtfsRoute(get(r, "route_id"), get(r, "route_short_name"), get(r, "route_long_name"),
                Integer.parseInt(get(r, "route_type")), get(r, "route_color"));
    }

    private static GtfsStop toStop(CSVRecord r) {
        String locationType = get(r, "location_type");
        return new GtfsStop(get(r, "stop_id"), get(r, "stop_code"), get(r, "stop_name"),
                coordinate(get(r, "stop_lat")), coordinate(get(r, "stop_lon")),
                locationType.isEmpty() ? 0 : Integer.parseInt(locationType), get(r, "parent_station"));
    }

    /** Coordinates are optional for station nodes and boarding areas; NaN when blank. */
    private static double coordinate(String value) {
        return value.isBlank() ? Double.NaN : Double.parseDouble(value);
    }

    private static GtfsFeedInfo toFeedInfo(CSVRecord r) {
        return new GtfsFeedInfo(get(r, "feed_version"), date(get(r, "feed_start_date")), date(get(r, "feed_end_date")));
    }

    private static Set<DayOfWeek> weekdays(CSVRecord r) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (DayOfWeek d : WEEK) {
            if ("1".equals(get(r, d.name().toLowerCase()))) days.add(d);
        }
        return days;
    }

    /** "H:MM:SS" or "HH:MM:SS", where hours can exceed 23 for trips running past midnight. */
    static int seconds(String time) {
        String[] parts = time.split(":");
        if (parts.length != 3) throw new IllegalArgumentException("Bad GTFS time: " + time);
        return Integer.parseInt(parts[0]) * 3600 + Integer.parseInt(parts[1]) * 60 + Integer.parseInt(parts[2]);
    }

    /** Value of an optional column; "" if the column or value is absent. */
    private static String get(CSVRecord r, String column) {
        return r.isMapped(column) && r.isSet(column) ? r.get(column) : "";
    }

    private static LocalDate date(String yyyymmdd) {
        return yyyymmdd.isEmpty() ? null : LocalDate.parse(yyyymmdd, GTFS_DATE);
    }
}
