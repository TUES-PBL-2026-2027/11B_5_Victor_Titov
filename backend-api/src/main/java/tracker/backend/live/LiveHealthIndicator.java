package tracker.backend.live;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

import tracker.backend.live.LiveFeeds.FeedState;

/**
 * Shown as "live" in /actuator/health: DOWN when passengers only get timetable times, because predictions or
 * vehicles couldn't be downloaded or have stopped updating. No trips at all is normal late at night.
 */
@Component
@ConditionalOnProperty(name = "live.enabled", havingValue = "true")
public class LiveHealthIndicator implements HealthIndicator {

    private final LiveFeeds feeds;
    private final LiveProperties properties;
    private final Clock clock;

    public LiveHealthIndicator(LiveFeeds feeds, LiveProperties properties, Clock clock) {
        this.feeds = feeds;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public Health health() {
        LiveFeeds.Status s = feeds.status();
        LiveData current = feeds.current();

        String problem = problem("predictions", s.predictions(), current.predictions().size(), s.startedAt());
        if (problem == null) problem = problem("vehicles", s.vehicles(), current.vehicles().size(), s.startedAt());
        Health.Builder health = problem == null ? Health.up() : Health.down().withDetail("problem", problem);

        health.withDetail("trips", current.predictions().size())
                .withDetail("liveTrips", current.vehicles().size())
                .withDetail("activeAlerts", current.alerts().size());
        addDetails(health, "predictions", s.predictions());
        addDetails(health, "vehicles", s.vehicles());
        addDetails(health, "alerts", s.alerts());
        return health.build();
    }

    private String problem(String name, FeedState<?> feed, int recent, Instant startedAt) {
        Instant since = feed.lastSuccess() != null ? feed.lastSuccess() : startedAt;
        if (Duration.between(since, clock.instant()).compareTo(properties.staleAfter()) > 0) {
            return "No " + name + " could be downloaded since " + since;
        }
        if (!feed.entities().isEmpty() && recent == 0) {
            return "The " + name + " feed has stopped updating";
        }
        return null;
    }

    private static void addDetails(Health.Builder health, String name, FeedState<?> feed) {
        if (feed.lastSuccess() != null) health.withDetail(name + "DownloadedAt", feed.lastSuccess().toString());
        if (feed.lastError() != null) health.withDetail(name + "Error", feed.lastError());
    }
}
