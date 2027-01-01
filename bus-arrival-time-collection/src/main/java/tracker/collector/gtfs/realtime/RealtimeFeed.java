package tracker.collector.gtfs.realtime;

import java.time.Instant;
import java.util.List;

/**
 * One download of a realtime feed.
 *
 * @param timestamp when the server generated the feed
 * @param entities  the feed's contents
 */
public record RealtimeFeed<T>(Instant timestamp, List<T> entities) {
}
