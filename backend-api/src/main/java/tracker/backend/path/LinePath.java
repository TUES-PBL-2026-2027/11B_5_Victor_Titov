package tracker.backend.path;

import java.util.List;

/**
 * The route of a line to draw on the map.
 *
 * @param points {@code [latitude, longitude]} each, from the first stop to the last
 */
public record LinePath(String routeId, int direction, List<double[]> points) {
}
