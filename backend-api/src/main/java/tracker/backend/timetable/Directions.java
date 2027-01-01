package tracker.backend.timetable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Works out which way each trip goes, because Sofia's data leaves direction_id empty.
 *
 * <p>A line's most common stop list is its main route. Any other stop list goes the same way if it moves
 * forward along the main route, and the opposite way if it moves backward. Comparing positions instead of stop
 * ids matters: the two directions usually stop across the street from each other under different ids, while
 * on some lines (28, 103, 150, 190, N4) they share part of their stops.
 */
final class Directions {

    /** The stops of one or more trips of a line, in order. */
    record Pattern(String routeId, List<String> stopIds) {
    }

    record Position(double lat, double lon) {
    }

    private Directions() {
    }

    /** Returns 0 or 1 for every pattern. */
    static Map<Pattern, Integer> assign(Map<Pattern, Integer> tripsPerPattern, Map<String, Position> stops) {
        Map<String, List<Pattern>> byRoute = new HashMap<>();
        tripsPerPattern.keySet().forEach(p -> byRoute.computeIfAbsent(p.routeId(), r -> new ArrayList<>()).add(p));

        Map<Pattern, Integer> directions = new HashMap<>();
        for (List<Pattern> patterns : byRoute.values()) {
            patterns.sort(Comparator.comparing((Pattern p) -> -tripsPerPattern.get(p))
                    .thenComparing(p -> String.join(",", p.stopIds())));
            List<Position> main = positions(patterns.getFirst(), stops);
            List<Pattern> same = new ArrayList<>();
            List<Pattern> opposite = new ArrayList<>();
            for (Pattern p : patterns) {
                (goesBackward(positions(p, stops), main) ? opposite : same).add(p);
            }
            // Links contain the direction (?dir=0), so its number must not depend on which way has more trips today
            boolean swap = !opposite.isEmpty() && firstStop(opposite).compareTo(firstStop(same)) < 0;
            same.forEach(p -> directions.put(p, swap ? 1 : 0));
            opposite.forEach(p -> directions.put(p, swap ? 0 : 1));
        }
        return directions;
    }

    private static String firstStop(List<Pattern> patterns) {
        return patterns.getFirst().stopIds().getFirst();
    }

    private static List<Position> positions(Pattern pattern, Map<String, Position> stops) {
        return pattern.stopIds().stream().map(stops::get).toList();
    }

    private static boolean goesBackward(List<Position> trip, List<Position> main) {
        int stepsForward = 0;
        int previous = nearest(trip.getFirst(), main);
        for (Position stop : trip) {
            int current = nearest(stop, main);
            stepsForward += Integer.signum(current - previous);
            previous = current;
        }
        if (stepsForward != 0) return stepsForward < 0;
        // Entirely beyond one end of the main route, e.g. a run to the depot: compare the overall heading
        double scale = Math.cos(Math.toRadians(main.getFirst().lat()));
        double heading = (trip.getLast().lat() - trip.getFirst().lat()) * (main.getLast().lat() - main.getFirst().lat())
                + (trip.getLast().lon() - trip.getFirst().lon()) * scale
                * (main.getLast().lon() - main.getFirst().lon()) * scale;
        return heading < 0;
    }

    /** Index of the main route's stop closest to this position. */
    private static int nearest(Position p, List<Position> main) {
        double scale = Math.cos(Math.toRadians(p.lat()));
        int nearest = 0;
        double shortest = Double.MAX_VALUE;
        for (int i = 0; i < main.size(); i++) {
            double distance = Math.hypot(main.get(i).lat() - p.lat(), (main.get(i).lon() - p.lon()) * scale);
            if (distance < shortest) {
                shortest = distance;
                nearest = i;
            }
        }
        return nearest;
    }
}
