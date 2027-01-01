package tracker.backend.path;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

import tracker.backend.timetable.Position;

/**
 * The path of a trip on the map, and where its stops are along it. Distances are in metres, calculated as if the
 * ground were flat. Over the size of Sofia that is off by less than 0.5%.
 */
public final class TripPath {

    /** A vehicle further from the path than this is on a detour, or its GPS is wrong. */
    private static final double MAX_DISTANCE = 50;
    /** How far past its next stop, or before the last one, GPS can put a vehicle. */
    private static final double GPS_MARGIN = 60;
    /** A vehicle's direction is that of the path from a little behind it to a little ahead. */
    private static final double BEHIND = 12.5;
    private static final double AHEAD = 50;
    private static final double METRES_PER_DEGREE = 111_200;

    /**
     * @param progress from the previous stop (0) to the next one (1)
     * @param bearing  the direction it is facing, in degrees clockwise from north
     */
    public record Placement(double progress, int bearing) {
    }

    private record Point(double x, double y) {
    }

    private final Position origin;
    private final double metresPerDegreeEast;
    private final List<Point> points;
    /** Distance from the start of the path to each point. */
    private final double[] along;
    private final List<String> stopIds;
    /** Distance from the start of the path to each stop. Never decreases. */
    private final double[] stopAlong;

    /**
     * @param shape the path; if it is missing, straight lines between the stops are used
     * @param stops where the stops are, in the same order as the ids
     */
    public TripPath(List<Position> shape, List<String> stopIds, List<Position> stops) {
        List<Position> positions = shape.size() > 1 ? shape : stops;
        origin = positions.getFirst();
        metresPerDegreeEast = METRES_PER_DEGREE * Math.cos(Math.toRadians(origin.lat()));
        points = positions.stream().map(this::toPoint).toList();
        along = new double[points.size()];
        for (int i = 1; i < along.length; i++) along[i] = along[i - 1] + distance(points.get(i - 1), points.get(i));
        this.stopIds = List.copyOf(stopIds);
        stopAlong = placeStops(stops.stream().map(this::toPoint).toList());
    }

    /** Null if the vehicle is not on the path, or not past the first stop yet. */
    public Placement place(Position vehicle, String nextStopId) {
        int next = stopIds.indexOf(nextStopId);
        if (next < 1) return null;
        double from = stopAlong[next - 1];
        double to = stopAlong[next];
        // Only between its two stops, because a path can use the same street twice
        double[] nearest = nearest(toPoint(vehicle), from - GPS_MARGIN, to + GPS_MARGIN);
        if (nearest[0] > MAX_DISTANCE) return null;

        Point behind = pointAt(nearest[1] - BEHIND);
        Point ahead = pointAt(nearest[1] + AHEAD);
        long bearing = Math.round(Math.toDegrees(Math.atan2(ahead.x() - behind.x(), ahead.y() - behind.y())));
        double progress = to > from ? Math.clamp((nearest[1] - from) / (to - from), 0, 1) : 1;
        return new Placement(Math.round(progress * 100) / 100.0, (int) Math.floorMod(bearing, 360L));
    }

    /** The path from the first stop to the last, without the points that make less difference than the tolerance. */
    public List<Position> simplified(double tolerance) {
        double from = stopAlong[0];
        double to = stopAlong[stopAlong.length - 1];
        List<Point> trimmed = new ArrayList<>();
        trimmed.add(pointAt(from));
        for (int i = 0; i < along.length; i++) {
            if (along[i] > from && along[i] < to) trimmed.add(points.get(i));
        }
        trimmed.add(pointAt(to));
        return simplify(trimmed, tolerance).stream().map(this::toPosition).toList();
    }

    /**
     * Finds the stops along the path so that they are as close to it as possible without ever going back. Taking the
     * nearest point for each stop alone could mix them up where a path passes the same place twice.
     */
    private double[] placeStops(List<Point> stops) {
        int segments = points.size() - 1;
        double[] result = new double[stops.size()];
        if (segments < 1) return result;
        double[][] position = new double[stops.size()][segments];
        int[][] previous = new int[stops.size()][segments]; // the segment of the stop before
        double[] cost = new double[segments]; // least total of squared distances with the current stop on this segment
        for (int s = 0; s < stops.size(); s++) {
            double[] newCost = new double[segments];
            int cheapest = 0;
            for (int i = 0; i < segments; i++) {
                // Either the stop before is on an earlier segment, or on this one and then not further along
                double[] nearest = nearestOnSegment(stops.get(s), i, 0, along[along.length - 1]);
                newCost[i] = cost[cheapest] + nearest[0] * nearest[0];
                position[s][i] = nearest[1];
                previous[s][i] = cheapest;
                if (s > 0) {
                    double[] afterPrevious = nearestOnSegment(stops.get(s), i, position[s - 1][i], along[along.length - 1]);
                    double sameSegment = cost[i] + afterPrevious[0] * afterPrevious[0];
                    if (i == 0 || sameSegment < newCost[i]) {
                        newCost[i] = sameSegment;
                        position[s][i] = afterPrevious[1];
                        previous[s][i] = i;
                    }
                }
                if (cost[i] < cost[cheapest]) cheapest = i;
            }
            cost = newCost;
        }
        int segment = 0;
        for (int i = 1; i < segments; i++) if (cost[i] < cost[segment]) segment = i;
        for (int s = stops.size() - 1; s >= 0; s--) {
            result[s] = position[s][segment];
            segment = previous[s][segment];
        }
        return result;
    }

    /** The nearest point between two distances along the path: how far away it is, and its distance along the path. */
    private double[] nearest(Point p, double from, double to) {
        double[] best = {Double.MAX_VALUE, 0};
        for (int i = 0; i < points.size() - 1; i++) {
            if (along[i + 1] < from || along[i] > to) continue;
            double[] candidate = nearestOnSegment(p, i, from, to);
            if (candidate[0] < best[0]) best = candidate;
        }
        return best;
    }

    private double[] nearestOnSegment(Point p, int i, double from, double to) {
        Point a = points.get(i);
        Point b = points.get(i + 1);
        double length = along[i + 1] - along[i];
        double ahead = length == 0 ? 0 : ((p.x() - a.x()) * (b.x() - a.x()) + (p.y() - a.y()) * (b.y() - a.y())) / length;
        double position = Math.min(Math.max(along[i] + Math.clamp(ahead, 0, length), from), to);
        return new double[] {distance(p, pointAt(position)), position};
    }

    private Point pointAt(double position) {
        int i = Arrays.binarySearch(along, position);
        if (i >= 0) return points.get(i);
        int after = -i - 1;
        if (after == 0) return points.getFirst();
        if (after == along.length) return points.getLast();
        return between(points.get(after - 1), points.get(after), (position - along[after - 1]) / (along[after] - along[after - 1]));
    }

    /** Douglas-Peucker: keeps the point furthest from the straight line, as long as it is too far to leave out. */
    private static List<Point> simplify(List<Point> line, double tolerance) {
        BitSet kept = new BitSet(line.size());
        kept.set(0);
        kept.set(line.size() - 1);
        var open = new ArrayDeque<int[]>();
        open.push(new int[] {0, line.size() - 1});
        while (!open.isEmpty()) {
            int[] part = open.pop();
            int furthest = -1;
            double distance = tolerance;
            for (int i = part[0] + 1; i < part[1]; i++) {
                double d = distanceToSegment(line.get(i), line.get(part[0]), line.get(part[1]));
                if (d > distance) {
                    distance = d;
                    furthest = i;
                }
            }
            if (furthest < 0) continue;
            kept.set(furthest);
            open.push(new int[] {part[0], furthest});
            open.push(new int[] {furthest, part[1]});
        }
        return kept.stream().mapToObj(line::get).toList();
    }

    private static double distanceToSegment(Point p, Point a, Point b) {
        double length = distance(a, b);
        if (length == 0) return distance(p, a);
        double share = ((p.x() - a.x()) * (b.x() - a.x()) + (p.y() - a.y()) * (b.y() - a.y())) / (length * length);
        return distance(p, between(a, b, Math.clamp(share, 0, 1)));
    }

    private static Point between(Point a, Point b, double share) {
        return new Point(a.x() + (b.x() - a.x()) * share, a.y() + (b.y() - a.y()) * share);
    }

    private static double distance(Point a, Point b) {
        return Math.hypot(a.x() - b.x(), a.y() - b.y());
    }

    private Point toPoint(Position p) {
        return new Point((p.lon() - origin.lon()) * metresPerDegreeEast, (p.lat() - origin.lat()) * METRES_PER_DEGREE);
    }

    private Position toPosition(Point p) {
        return new Position(origin.lat() + p.y() / METRES_PER_DEGREE, origin.lon() + p.x() / metresPerDegreeEast);
    }
}
