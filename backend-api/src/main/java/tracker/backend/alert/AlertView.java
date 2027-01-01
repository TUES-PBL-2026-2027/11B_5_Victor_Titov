package tracker.backend.alert;

import java.util.List;
import java.util.Map;

import tracker.backend.timetable.Line;

/**
 * A service change, as sent to the web app.
 *
 * @param effect GTFS-Realtime effect, e.g. {@code DETOUR}, {@code STOP_MOVED}
 * @param title  by language code ("bg", "en"); Sofia leaves it empty so far
 * @param text   plain text by language code
 * @param lines  all lines it affects
 */
public record AlertView(String id, String effect, Map<String, String> title, Map<String, String> text, List<Line> lines) {
}
