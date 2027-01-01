package tracker.collector.gtfs.realtime;

import java.time.Instant;

/**
 * @param stopId      GTFS stop id, e.g. {@code A0338}; maps to a 4-digit stop code via the schedule
 * @param arrivalTime predicted arrival, or null if the feed gives none for this stop
 * @param status      whether the vehicle will serve the stop
 */
public record StopPrediction(String stopId, Instant arrivalTime, Status status) {

    public enum Status {
        /** Normal upcoming stop. */
        SCHEDULED,
        /** The vehicle won't stop here (e.g. detour). */
        SKIPPED,
        /** Still on the route, but the feed has no prediction for it. */
        NO_DATA
    }

    public StopPrediction(String stopId, Instant arrivalTime) {
        this(stopId, arrivalTime, Status.SCHEDULED);
    }
}
