package tracker.backend.live;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import tracker.backend.gtfs.GtfsClient;
import tracker.backend.gtfs.RealtimeFeed;
import tracker.backend.gtfs.ServiceAlert;
import tracker.backend.gtfs.TripPrediction;
import tracker.backend.gtfs.VehiclePosition;

/**
 * Keeps the latest live data in memory, downloaded once for all users. If a feed fails, its last data stays
 * until it is stale. The age that counts is that of each prediction and vehicle, so this also covers a feed
 * that still answers but has stopped updating.
 */
@Component
public class LiveFeeds {

    private static final Logger log = LoggerFactory.getLogger(LiveFeeds.class);

    private final LiveProperties properties;
    private final Clock clock;
    private final Instant startedAt;
    private final Feed<TripPrediction> predictions;
    private final Feed<VehiclePosition> vehicles;
    private final Feed<ServiceAlert> alerts;

    public LiveFeeds(GtfsClient client, LiveProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        this.startedAt = clock.instant();
        this.predictions = new Feed<>("trip-updates", client::fetchTripPredictions);
        this.vehicles = new Feed<>("vehicle-positions", client::fetchVehiclePositions);
        this.alerts = new Feed<>("alerts", client::fetchAlerts);
    }

    /** Predictions and vehicles together, so that they match. Either one can fail without the other. */
    void pollTrips() {
        predictions.poll();
        vehicles.poll();
    }

    void pollAlerts() {
        alerts.poll();
    }

    public LiveData current() {
        Instant now = clock.instant();
        Map<String, TripPrediction> recentPredictions =
                recentByTrip(predictions.state.entities(), TripPrediction::tripId, TripPrediction::updatedAt, now);
        return new LiveData(
                recentPredictions,
                recentByTrip(vehicles.state.entities(), VehiclePosition::tripId, VehiclePosition::reportedAt, now),
                alerts.state.entities().stream().filter(a -> a.isActive(now)).toList(),
                recentPredictions.isEmpty() ? null : predictions.state.lastSuccess());
    }

    private <T> Map<String, T> recentByTrip(List<T> entities, Function<T, String> tripId, Function<T, Instant> time, Instant now) {
        Instant oldest = now.minus(properties.staleAfter());
        Map<String, T> recent = new HashMap<>();
        for (T entity : entities) {
            Instant t = time.apply(entity);
            if (t != null && !t.isBefore(oldest)) recent.put(tripId.apply(entity), entity);
        }
        return recent;
    }

    /** For the health check. */
    record Status(Instant startedAt, FeedState<TripPrediction> predictions, FeedState<VehiclePosition> vehicles,
                  FeedState<ServiceAlert> alerts) {
    }

    Status status() {
        return new Status(startedAt, predictions.state, vehicles.state, alerts.state);
    }

    /**
     * @param lastSuccess when this was downloaded, or null if it never was
     * @param lastError   why the latest download failed, or null if it succeeded
     */
    record FeedState<T>(List<T> entities, Instant lastSuccess, String lastError) {
    }

    private final class Feed<T> {

        private final String name;
        private final Supplier<RealtimeFeed<T>> download;
        private volatile FeedState<T> state = new FeedState<>(List.of(), null, null);

        Feed(String name, Supplier<RealtimeFeed<T>> download) {
            this.name = name;
            this.download = download;
        }

        void poll() {
            FeedState<T> before = state;
            try {
                List<T> entities = download.get().entities();
                state = new FeedState<>(entities, clock.instant(), null);
                if (before.lastError() != null) log.info("The {} feed works again", name);
            } catch (RuntimeException e) {
                state = new FeedState<>(before.entities(), before.lastSuccess(), e.toString());
                // Once per outage, not every 15 seconds
                if (before.lastError() == null) log.warn("The {} feed failed, will keep trying: {}", name, e.toString());
            }
        }
    }
}
