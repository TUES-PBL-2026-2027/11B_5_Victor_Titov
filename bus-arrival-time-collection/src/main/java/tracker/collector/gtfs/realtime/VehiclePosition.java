package tracker.collector.gtfs.realtime;

import java.time.Instant;

import com.google.transit.realtime.GtfsRealtime.VehiclePosition.CongestionLevel;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition.OccupancyStatus;

/**
 * Where a vehicle is right now.
 *
 * @param vehicleId  fleet number with mode prefix, e.g. {@code A2013}, {@code TB2803}
 * @param tripId     trip it is serving
 * @param routeId    route it is serving
 * @param speed      speed as reported; Sofia's values look like km/h even though the GTFS spec says m/s
 * @param nextStopId stop the vehicle is heading to
 * @param timestamp  when the position was measured
 */
public record VehiclePosition(
        String vehicleId,
        String tripId,
        String routeId,
        double latitude,
        double longitude,
        float speed,
        String nextStopId,
        Instant timestamp,
        CongestionLevel congestionLevel,
        OccupancyStatus occupancyStatus) {
}
