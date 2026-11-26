package tracker.collector.gtfs.schedule;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;

import tracker.collector.gtfs.GtfsFeedException;

/**
 * Reads the static GTFS ZIP as a stream, keeping only the files this app needs.
 * Other files (stop_times.txt, shapes.txt, ...) are skipped without being loaded.
 */
public final class GtfsScheduleParser {

    private static final CSVFormat CSV = CSVFormat.DEFAULT.builder()
            .setHeader()
            .setSkipHeaderRecord(true)
            .setIgnoreSurroundingSpaces(true)
            .get();
    private static final DateTimeFormatter GTFS_DATE = DateTimeFormatter.BASIC_ISO_DATE;

    private GtfsScheduleParser() {
    }

    public static GtfsSchedule parse(InputStream zip) {
        GtfsFeedInfo feedInfo = null;
        List<GtfsRoute> routes = null;
        List<GtfsStop> stops = null;
        try (var in = new ZipInputStream(zip, StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                switch (entry.getName()) {
                    case "routes.txt" -> routes = readCsv(in, GtfsScheduleParser::toRoute);
                    case "stops.txt" -> stops = readCsv(in, GtfsScheduleParser::toStop);
                    case "feed_info.txt" -> feedInfo = readCsv(in, GtfsScheduleParser::toFeedInfo).stream()
                            .findFirst().orElse(null);
                    default -> { /* not needed */ }
                }
            }
        } catch (IOException | UncheckedIOException e) {
            throw new GtfsFeedException("Could not read the static GTFS feed", e);
        }
        if (routes == null || stops == null) {
            throw new GtfsFeedException("Static GTFS feed is missing routes.txt or stops.txt");
        }
        return new GtfsSchedule(feedInfo, routes, stops);
    }

    private static <T> List<T> readCsv(InputStream zipEntry, Function<CSVRecord, T> mapper) throws IOException {
        // Don't close this reader: that would close the whole ZIP stream
        Reader reader = skipByteOrderMark(new InputStreamReader(zipEntry, StandardCharsets.UTF_8));
        List<T> result = new ArrayList<>();
        for (CSVRecord record : CSV.parse(reader)) {
            result.add(mapper.apply(record));
        }
        return List.copyOf(result);
    }

    private static Reader skipByteOrderMark(Reader reader) throws IOException {
        var pushback = new PushbackReader(reader, 1);
        int first = pushback.read();
        if (first != -1 && first != '﻿') pushback.unread(first);
        return pushback;
    }

    private static GtfsRoute toRoute(CSVRecord r) {
        return new GtfsRoute(get(r, "route_id"), get(r, "route_short_name"), get(r, "route_long_name"),
                Integer.parseInt(get(r, "route_type")), get(r, "route_color"));
    }

    private static GtfsStop toStop(CSVRecord r) {
        String locationType = get(r, "location_type");
        return new GtfsStop(get(r, "stop_id"), get(r, "stop_code"), get(r, "stop_name"),
                Double.parseDouble(get(r, "stop_lat")), Double.parseDouble(get(r, "stop_lon")),
                locationType.isEmpty() ? 0 : Integer.parseInt(locationType), get(r, "parent_station"));
    }

    private static GtfsFeedInfo toFeedInfo(CSVRecord r) {
        return new GtfsFeedInfo(get(r, "feed_version"), date(get(r, "feed_start_date")), date(get(r, "feed_end_date")));
    }

    /** Value of an optional column; "" if the column or value is absent. */
    private static String get(CSVRecord r, String column) {
        return r.isMapped(column) && r.isSet(column) ? r.get(column) : "";
    }

    private static LocalDate date(String yyyymmdd) {
        return yyyymmdd.isEmpty() ? null : LocalDate.parse(yyyymmdd, GTFS_DATE);
    }
}
