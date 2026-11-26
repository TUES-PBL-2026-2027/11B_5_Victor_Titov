package tracker.collector.arrival;

import java.time.OffsetDateTime;

/** A vehicle of a line arriving at a stop. */
public record Arrival(short lineId, short stopCode, OffsetDateTime arrivedAt) {
}
