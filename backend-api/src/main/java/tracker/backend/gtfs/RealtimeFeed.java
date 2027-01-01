package tracker.backend.gtfs;

import java.time.Instant;
import java.util.List;

/**
 * One download of a live feed.
 *
 * @param timestamp when the server generated it. Sofia's server does that for every request, so this says
 *                  nothing about the age of the contents.
 */
public record RealtimeFeed<T>(Instant timestamp, List<T> entities) {
}
