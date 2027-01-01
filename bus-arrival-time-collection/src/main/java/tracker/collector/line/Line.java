package tracker.collector.line;

/**
 * @param routeId the GTFS route id, e.g. {@code A4}; unlike {@code name}, it is unique
 * @param name    as shown to passengers, e.g. {@code 11}
 */
public record Line(short id, String routeId, TransportType transportType, String name) {
}
