package tracker.backend.timetable;

import java.time.Instant;

/**
 * The timetable in the database.
 *
 * @param fingerprint changes when the downloaded file, the import settings or the import code change
 */
public record TimetableImport(String fingerprint, Instant importedAt) {
}
