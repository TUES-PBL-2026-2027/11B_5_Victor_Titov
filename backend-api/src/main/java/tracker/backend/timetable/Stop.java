package tracker.backend.timetable;

/**
 * A stop as passengers know it: all platforms with the same code.
 *
 * @param code the 4 digits on the sign, or an id like {@code M7} for metro stations
 */
public record Stop(String code, String name, double lat, double lon) {
}
