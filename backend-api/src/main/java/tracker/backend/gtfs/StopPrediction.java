package tracker.backend.gtfs;

import java.time.Instant;

/**
 * @param stopId  identifies the stop within the trip: Sofia's feed gives no stop_sequence, and no trip visits a stop twice
 * @param time    predicted arrival, or null if the feed has none for this stop
 * @param skipped the vehicle won't stop here, e.g. because of a detour
 */
public record StopPrediction(String stopId, Instant time, boolean skipped) {
}
