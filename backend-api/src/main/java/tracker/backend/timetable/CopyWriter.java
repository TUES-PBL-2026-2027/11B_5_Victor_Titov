package tracker.backend.timetable;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.postgresql.PGConnection;
import org.postgresql.copy.PGCopyOutputStream;

/** Adds rows to a table with PostgreSQL's COPY, which is far faster than INSERT for the timetable's 2 million rows. */
final class CopyWriter implements AutoCloseable {

    private final CSVPrinter csv;
    private long rows;

    CopyWriter(Connection connection, String tableAndColumns) throws SQLException {
        try {
            var copy = new PGCopyOutputStream(connection.unwrap(PGConnection.class),
                    "COPY " + tableAndColumns + " FROM STDIN WITH (FORMAT csv)", 1 << 16);
            csv = new CSVPrinter(new OutputStreamWriter(copy, StandardCharsets.UTF_8), CSVFormat.POSTGRESQL_CSV);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Null values are stored as NULL. */
    void add(Object... values) {
        try {
            csv.printRecord(values);
            rows++;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    long rows() {
        return rows;
    }

    /** Sends the remaining rows. Throws if the database refused any. */
    @Override
    public void close() {
        try {
            csv.close(true);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
