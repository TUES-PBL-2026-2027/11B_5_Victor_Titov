package tracker.collector.arrival;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * One page of arrivals, oldest first.
 *
 * @param nextFrom null on the last page; otherwise repeat the request with {@code from} set to this
 *                 (and everything else the same) to get the next page
 */
public record ArrivalPage(List<RecordedArrival> arrivals, OffsetDateTime nextFrom) {
}
