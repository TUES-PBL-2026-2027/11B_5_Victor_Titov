package tracker.backend.live;

import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import tracker.backend.timetable.TimetableRepository;
import tracker.backend.timetable.TimetableService;

/** Runs the live feed downloads on schedule. */
@Component
@ConditionalOnProperty(name = {"live.enabled", "timetable.enabled"}, havingValue = "true")
class LivePolling {

    private static final Logger log = LoggerFactory.getLogger(LivePolling.class);
    /** More unknown trips than this means the live feeds have moved on to a new timetable. */
    private static final double MAX_UNKNOWN_SHARE = 0.05;

    private final LiveFeeds feeds;
    private final TimetableRepository timetable;
    private final TimetableService timetableService;
    private final ApplicationEventPublisher events;

    LivePolling(LiveFeeds feeds, TimetableRepository timetable, TimetableService timetableService,
                ApplicationEventPublisher events) {
        this.feeds = feeds;
        this.timetable = timetable;
        this.timetableService = timetableService;
        this.events = events;
    }

    @Scheduled(fixedDelayString = "${live.poll-interval}")
    void pollTrips() {
        feeds.pollTrips();
        events.publishEvent(new LiveDataUpdated());
    }

    @Scheduled(fixedDelayString = "${live.alerts-poll-interval}")
    void pollAlerts() {
        feeds.pollAlerts();
    }

    /** Live data is matched to the timetable by trip id, so an outdated timetable would hide it. */
    @Scheduled(initialDelay = 2, fixedDelay = 5, timeUnit = TimeUnit.MINUTES)
    void checkThatTheTimetableKnowsTheTrips() {
        Set<String> trips = feeds.current().predictions().keySet();
        int unknown = timetable.countUnknownTrips(trips);
        if (unknown > trips.size() * MAX_UNKNOWN_SHARE) {
            log.info("{} of {} live trips are not in the timetable, so it will be checked early", unknown, trips.size());
            timetableService.checkSoon();
        }
    }
}
