package tracker.backend.gtfs;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * A service change such as a detour or a moved stop.
 *
 * @param effect      GTFS-Realtime effect, e.g. {@code DETOUR}, {@code STOP_MOVED}
 * @param routeIds    affected lines
 * @param stopIds     affected stops; Sofia only names lines so far
 * @param header      title by language code ("bg", "en")
 * @param description full text by language code. HTML from outside: clean it before showing it on a page.
 */
public record ServiceAlert(String id, String effect, List<ActivePeriod> activePeriods, List<String> routeIds,
                           List<String> stopIds, Map<String, String> header, Map<String, String> description) {

    /** Either end may be null, meaning open-ended. */
    public record ActivePeriod(Instant start, Instant end) {

        boolean contains(Instant time) {
            return (start == null || !time.isBefore(start)) && (end == null || time.isBefore(end));
        }
    }

    /** An alert without periods is active as long as it is in the feed. */
    public boolean isActive(Instant time) {
        return activePeriods.isEmpty() || activePeriods.stream().anyMatch(p -> p.contains(time));
    }
}
