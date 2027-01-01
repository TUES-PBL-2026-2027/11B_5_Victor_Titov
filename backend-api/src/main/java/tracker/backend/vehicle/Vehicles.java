package tracker.backend.vehicle;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import tracker.backend.gtfs.VehiclePosition;
import tracker.backend.live.LiveData;
import tracker.backend.live.LiveFeeds;
import tracker.backend.path.TripPath.Placement;
import tracker.backend.path.TripPaths;
import tracker.backend.path.TripPaths.TripOnPath;
import tracker.backend.timetable.Position;
import tracker.backend.timetable.TimetableRepository;

/** The vehicles on the road, with their place on the route. */
@Service
public class Vehicles {

    private final TimetableRepository timetable;
    private final TripPaths tripPaths;
    private final LiveFeeds liveFeeds;

    public Vehicles(TimetableRepository timetable, TripPaths tripPaths, LiveFeeds liveFeeds) {
        this.timetable = timetable;
        this.tripPaths = tripPaths;
        this.liveFeeds = liveFeeds;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public VehiclesView all() {
        LiveData live = liveFeeds.current();
        return new VehiclesView(live.updatedAt(), onRoutes(List.copyOf(live.vehicles().values())));
    }

    /** Call this in a transaction. */
    public List<Vehicle> ofLine(String routeId, int direction, LiveData live) {
        return onRoutes(live.vehicles().values().stream().filter(v -> v.routeId().equals(routeId)).toList())
                .stream().filter(v -> v.direction() == direction).toList();
    }

    /** Vehicles on trips that are not in the timetable are left out. */
    private List<Vehicle> onRoutes(List<VehiclePosition> positions) {
        Map<String, TripOnPath> trips = tripPaths.find(positions.stream().map(VehiclePosition::tripId).toList());
        Map<String, String> codes = timetable.stopCodes(positions.stream().map(VehiclePosition::nextStopId).distinct().toList());
        return positions.stream()
                .map(v -> trips.containsKey(v.tripId()) ? vehicle(v, trips.get(v.tripId()), codes.get(v.nextStopId())) : null)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(Vehicle::vehicleId))
                .toList();
    }

    private static Vehicle vehicle(VehiclePosition v, TripOnPath on, String nextStopCode) {
        Placement placement = on.path().place(new Position(v.lat(), v.lon()), v.nextStopId());
        return new Vehicle(v.vehicleId(), v.tripId(), on.trip().routeId(), on.trip().direction(), on.trip().headsign(),
                v.lat(), v.lon(), nextStopCode, placement == null ? null : placement.progress(),
                placement == null ? null : placement.bearing(), v.reportedAt());
    }
}
