package tracker.collector.gtfs.schedule;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Builds small static GTFS ZIPs for tests. */
public final class TestGtfsZip {

    private final Map<String, String> files = new LinkedHashMap<>();

    public static TestGtfsZip sofia() {
        return new TestGtfsZip().file("agency.txt", "agency_id,agency_name,agency_timezone\nA,ЦГМ,Europe/Sofia\n");
    }

    public TestGtfsZip file(String name, String content) {
        files.put(name, content);
        return this;
    }

    public InputStream stream() {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var f : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(f.getKey()));
                zip.write(f.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new ByteArrayInputStream(bytes.toByteArray());
    }

    public GtfsSchedule parse() {
        return GtfsScheduleParser.parse(stream());
    }
}
