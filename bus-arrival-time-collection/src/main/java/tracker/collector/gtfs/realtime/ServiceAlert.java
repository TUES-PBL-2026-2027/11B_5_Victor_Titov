package tracker.collector.gtfs.realtime;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.google.transit.realtime.GtfsRealtime.Alert.Cause;
import com.google.transit.realtime.GtfsRealtime.Alert.Effect;

/**
 * A service change such as a detour or a moved stop.
 *
 * @param routeIds    affected routes
 * @param stopIds     affected stops
 * @param header      short title by language code ("bg", "en"); often empty in Sofia's feed
 * @param description full text by language code; Sofia sends HTML here
 * @param url         link by language code
 */
public record ServiceAlert(
        String id,
        Cause cause,
        Effect effect,
        List<ActivePeriod> activePeriods,
        List<String> routeIds,
        List<String> stopIds,
        Map<String, String> header,
        Map<String, String> description,
        Map<String, String> url) {

    /** Either end may be null, meaning open-ended. */
    public record ActivePeriod(Instant start, Instant end) {
    }
}
