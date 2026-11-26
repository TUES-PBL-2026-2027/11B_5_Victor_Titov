package tracker.collector.gtfs.realtime;

import java.time.Instant;

/**
 * @param stopId      GTFS stop id, e.g. {@code A0338}; maps to a 4-digit stop code via the schedule
 * @param arrivalTime predicted arrival
 */
public record StopPrediction(String stopId, Instant arrivalTime) {
}
