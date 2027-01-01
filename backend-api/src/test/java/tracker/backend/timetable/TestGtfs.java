package tracker.backend.timetable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Builds small static GTFS ZIPs for tests. */
public final class TestGtfs {

    private final Map<String, String> files = new LinkedHashMap<>();

    /** A bus line with one trip each way, and a metro line whose stop 7 has the same code as bus stop 0007. */
    public static TestGtfs small() {
        return new TestGtfs()
                .file("routes.txt", """
                        \uFEFFroute_id,route_short_name,route_long_name,route_type,route_color
                        A1,11,"Изток, Запад",3,BE1E2D
                        TB35,60,,11,
                        TB2,2,,11,
                        M1,M1,,1,
                        """)
                .file("stops.txt", """
                        stop_id,stop_code,stop_name,stop_lat,stop_lon,location_type
                        A0007,0007,Запад,42.70,23.30,0
                        A0008,0008,Изток,42.70,23.40,0
                        A0009,0009,Неизползвана,42.70,23.50,0
                        M7,7,СЕРДИКА,42.69,23.32,0
                        M8,,СУ,42.69,23.33,0
                        ENTRANCE,,,42.69,23.33,2
                        """)
                .file("trips.txt", """
                        trip_id,route_id,service_id,trip_headsign,direction_id,shape_id
                        east,A1,S1,ИЗТОК,,P1
                        west,A1,S1,ЗАПАД,,
                        metro,M1,S1,СУ,,
                        """)
                .file("stop_times.txt", """
                        trip_id,arrival_time,departure_time,stop_id,stop_sequence
                        east,25:10:00,25:11:00,A0008,2
                        east,24:50:00,24:50:00,A0007,1
                        west,8:00:00,8:00:00,A0008,1
                        west,8:20:00,8:20:00,A0007,2
                        metro,9:00:00,9:00:00,M7,1
                        metro,9:02:00,9:02:00,M8,2
                        """)
                .file("shapes.txt", """
                        shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence
                        P1,42.70,23.30,1
                        P1,42.70,23.40,2
                        """)
                .file("calendar_dates.txt", """
                        service_id,date,exception_type
                        S1,20270104,1
                        S1,20270105,1
                        """);
    }

    public TestGtfs file(String name, String content) {
        files.put(name, content);
        return this;
    }

    public TestGtfs without(String name) {
        files.remove(name);
        return this;
    }

    public TestGtfs addRow(String name, String row) {
        files.merge(name, row + "\n", String::concat);
        return this;
    }

    public Path writeTo(Path file) {
        try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
            for (var f : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(f.getKey()));
                zip.write(f.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return file;
    }
}
