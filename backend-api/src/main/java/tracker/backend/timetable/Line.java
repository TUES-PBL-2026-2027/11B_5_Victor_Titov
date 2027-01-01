package tracker.backend.timetable;

/**
 * @param routeId identifies the line; names are not unique (bus 11 and tram 11 both exist)
 * @param name    the number passengers see
 * @param color   e.g. {@code #BE1E2D}, or null
 */
public record Line(String routeId, String name, TransportType type, String color) {
}
