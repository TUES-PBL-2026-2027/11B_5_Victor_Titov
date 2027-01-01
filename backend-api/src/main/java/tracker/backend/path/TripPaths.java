package tracker.backend.path;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import tracker.backend.timetable.Position;
import tracker.backend.timetable.TimetableImport;
import tracker.backend.timetable.TimetableImporter;
import tracker.backend.timetable.TimetableRepository;
import tracker.backend.timetable.TimetableRepository.TripRoute;

/** The paths of trips. Kept in memory until the timetable changes, because the map needs hundreds every 15 seconds. */
@Component
public class TripPaths {

    public record TripOnPath(TripRoute trip, TripPath path) {
    }

    private record Key(String shapeId, List<String> stopIds) {
    }

    private record Cache(Optional<TimetableImport> timetable, Map<String, TripOnPath> trips, Map<Key, TripPath> paths) {
    }

    private final TimetableRepository timetable;
    private final TimetableImporter importer;
    private volatile Cache cache = new Cache(Optional.empty(), new ConcurrentHashMap<>(), new ConcurrentHashMap<>());

    public TripPaths(TimetableRepository timetable, TimetableImporter importer) {
        this.timetable = timetable;
        this.importer = importer;
    }

    /** By trip id. Trips that are not in the timetable are left out. Call this in a transaction. */
    public Map<String, TripOnPath> find(Collection<String> tripIds) {
        Cache current = cache;
        Optional<TimetableImport> loaded = importer.current();
        if (!current.timetable().equals(loaded)) {
            current = new Cache(loaded, new ConcurrentHashMap<>(), new ConcurrentHashMap<>());
            cache = current;
        }
        Map<String, TripOnPath> known = current.trips();
        load(tripIds.stream().filter(id -> !known.containsKey(id)).toList(), current);

        Map<String, TripOnPath> found = new HashMap<>();
        for (String id : tripIds) {
            TripOnPath trip = known.get(id);
            if (trip != null) found.put(id, trip);
        }
        return found;
    }

    private void load(List<String> tripIds, Cache into) {
        if (tripIds.isEmpty()) return;
        List<TripRoute> trips = timetable.tripRoutes(tripIds);
        List<TripRoute> newPaths = new ArrayList<>(trips);
        newPaths.removeIf(t -> into.paths().containsKey(key(t)));
        Map<String, TripPath> byTrip = build(newPaths);
        newPaths.forEach(t -> into.paths().put(key(t), byTrip.get(t.tripId())));
        trips.forEach(t -> into.trips().put(t.tripId(), new TripOnPath(t, into.paths().get(key(t)))));
    }

    /** The paths of these trips, by trip id. */
    Map<String, TripPath> build(List<TripRoute> trips) {
        Map<String, List<Position>> shapes = timetable.shapes(
                trips.stream().map(TripRoute::shapeId).filter(s -> s != null).distinct().toList());
        Map<String, Position> stops = timetable.stopPositions(trips.stream().flatMap(t -> t.stopIds().stream()).distinct().toList());
        Map<String, TripPath> paths = new HashMap<>();
        for (TripRoute t : trips) {
            List<Position> shape = t.shapeId() == null ? List.of() : shapes.getOrDefault(t.shapeId(), List.of());
            paths.put(t.tripId(), new TripPath(shape, t.stopIds(), t.stopIds().stream().map(stops::get).toList()));
        }
        return paths;
    }

    private static Key key(TripRoute trip) {
        return new Key(trip.shapeId(), trip.stopIds());
    }
}
