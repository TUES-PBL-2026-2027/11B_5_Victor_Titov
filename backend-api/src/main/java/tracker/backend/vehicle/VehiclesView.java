package tracker.backend.vehicle;

import java.time.Instant;
import java.util.List;

/** @param updatedAt when the live data was downloaded, or null if there is none */
public record VehiclesView(Instant updatedAt, List<Vehicle> vehicles) {
}
