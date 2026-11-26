package tracker.collector.gtfs.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;

import tracker.collector.gtfs.GtfsFeedException;

class GtfsScheduleParserTest {

    @Test
    void readsRoutesStopsAndFeedInfoAndSkipsOtherFiles() throws IOException {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("agency.txt", "agency_id,agency_name\nA,ЦГМ\n");
        // with a byte-order mark and a quoted name containing a comma
        files.put("routes.txt", "﻿route_id,agency_id,route_short_name,route_long_name,route_type,route_color\n"
                + "A4,A,11,\"ОВЧА КУПЕЛ-2, ГЕО МИЛЕВ\",3,BE1E2D\n"
                + "TB2,A,11,ПЛОЩАД НА АВИАЦИЯТА,11,27AAE1\n"
                + "A240,A,6ТМ,ЗАМЕСТВАЩ,3,\n");
        files.put("stop_times.txt", "trip_id,arrival_time\nx,12:00:00\n");
        files.put("stops.txt", "stop_id,stop_code,stop_name,stop_lat,stop_lon,location_type,parent_station\n"
                + "A0328,0328,БУЛ. К. ВЕЛИЧКОВ,42.70669,23.29991,0,\n"
                + "M18,18,МЛАДОСТ III,42.65,23.38,,MS18\n");
        files.put("feed_info.txt", "feed_publisher_name,feed_start_date,feed_end_date,feed_version\n"
                + "ЦГМ,20261126,20271126,1.2\n");

        GtfsSchedule schedule = GtfsScheduleParser.parse(zip(files));

        assertThat(schedule.routes()).containsExactly(
                new GtfsRoute("A4", "11", "ОВЧА КУПЕЛ-2, ГЕО МИЛЕВ", GtfsRoute.BUS, "BE1E2D"),
                new GtfsRoute("TB2", "11", "ПЛОЩАД НА АВИАЦИЯТА", GtfsRoute.TROLLEYBUS, "27AAE1"),
                new GtfsRoute("A240", "6ТМ", "ЗАМЕСТВАЩ", GtfsRoute.BUS, ""));
        assertThat(schedule.stops()).containsExactly(
                new GtfsStop("A0328", "0328", "БУЛ. К. ВЕЛИЧКОВ", 42.70669, 23.29991, 0, ""),
                new GtfsStop("M18", "18", "МЛАДОСТ III", 42.65, 23.38, 0, "MS18"));
        assertThat(schedule.feedInfo()).isEqualTo(
                new GtfsFeedInfo("1.2", LocalDate.of(2026, 11, 26), LocalDate.of(2027, 11, 26)));
    }

    @Test
    void missingRequiredFileIsAnError() throws IOException {
        assertThatThrownBy(() -> GtfsScheduleParser.parse(zip(Map.of("agency.txt", "agency_id\nA\n"))))
                .isInstanceOf(GtfsFeedException.class)
                .hasMessageContaining("routes.txt");
    }

    private static ByteArrayInputStream zip(Map<String, String> files) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                zip.write(file.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return new ByteArrayInputStream(bytes.toByteArray());
    }
}
