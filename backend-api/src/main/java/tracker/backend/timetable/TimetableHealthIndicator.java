package tracker.backend.timetable;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.stereotype.Component;

/** Shown as "timetable" in /actuator/health: DOWN without a timetable, or if it couldn't be checked for a day. */
@Component
@ConditionalOnProperty(name = "timetable.enabled", havingValue = "true")
public class TimetableHealthIndicator implements HealthIndicator {

    /** Time after startup to load the first timetable. */
    static final Duration STARTUP_GRACE = Duration.ofMinutes(5);
    static final Duration OUTDATED_AFTER = Duration.ofDays(1);

    private final TimetableService timetable;
    private final Clock clock;

    public TimetableHealthIndicator(TimetableService timetable, Clock clock) {
        this.timetable = timetable;
        this.clock = clock;
    }

    @Override
    public Health health() {
        TimetableService.Status s = timetable.status();
        Instant now = clock.instant();
        Instant lastChecked = s.lastChecked() != null ? s.lastChecked() : s.startedAt();

        Health.Builder health;
        if (s.current() == null) {
            boolean starting = Duration.between(s.startedAt(), now).compareTo(STARTUP_GRACE) < 0;
            health = Health.status(starting ? Status.UNKNOWN : Status.DOWN).withDetail("problem", "No timetable loaded");
        } else if (Duration.between(lastChecked, now).compareTo(OUTDATED_AFTER) > 0) {
            health = Health.down().withDetail("problem", "The timetable could not be checked since " + lastChecked);
        } else {
            health = Health.up();
        }
        if (s.current() != null) health.withDetail("importedAt", s.current().importedAt().toString());
        if (s.lastChecked() != null) health.withDetail("lastChecked", s.lastChecked().toString());
        if (s.lastError() != null) health.withDetail("lastError", s.lastError());
        return health.build();
    }
}
