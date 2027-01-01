package tracker.backend.gtfs;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;

/** A downloaded static GTFS ZIP. Its CSV files are read row by row, in any order. */
public final class GtfsZip implements AutoCloseable {

    private static final CSVFormat CSV = CSVFormat.DEFAULT.builder()
            .setHeader()
            .setSkipHeaderRecord(true)
            .setIgnoreSurroundingSpaces(true)
            .get();

    private final ZipFile zip;

    public GtfsZip(Path file) {
        try {
            zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new GtfsFeedException("The timetable is not a readable ZIP: " + e.getMessage(), e);
        }
    }

    public void forEachRow(String fileName, Consumer<CSVRecord> consumer) {
        if (!forEachRowIfPresent(fileName, consumer)) {
            throw new GtfsFeedException("The timetable has no " + fileName);
        }
    }

    /** Returns false if the ZIP doesn't have this file. */
    public boolean forEachRowIfPresent(String fileName, Consumer<CSVRecord> consumer) {
        ZipEntry entry = zip.getEntry(fileName);
        if (entry == null) return false;
        try (Reader reader = skipByteOrderMark(new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8))) {
            for (CSVRecord row : CSV.parse(reader)) {
                consumer.accept(row);
            }
            return true;
        } catch (IOException | UncheckedIOException e) {
            throw new GtfsFeedException("Could not read " + fileName + ": " + e.getMessage(), e);
        }
    }

    /** Value of a column, or null if the column is absent or blank. */
    public static String optional(CSVRecord row, String column) {
        if (!row.isMapped(column) || !row.isSet(column)) return null;
        String value = row.get(column);
        return value.isBlank() ? null : value;
    }

    public static String required(CSVRecord row, String column) {
        String value = optional(row, column);
        if (value == null) {
            throw new GtfsFeedException("Row " + row.getRecordNumber() + " has no " + column + ": " + row.toMap());
        }
        return value;
    }

    private static Reader skipByteOrderMark(Reader reader) throws IOException {
        var pushback = new PushbackReader(reader, 1);
        int first = pushback.read();
        if (first != -1 && first != '\uFEFF') pushback.unread(first);
        return pushback;
    }

    @Override
    public void close() {
        try {
            zip.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
