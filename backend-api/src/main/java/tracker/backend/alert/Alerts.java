package tracker.backend.alert;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.springframework.stereotype.Component;

import tracker.backend.gtfs.ServiceAlert;
import tracker.backend.live.LiveData;
import tracker.backend.timetable.Line;
import tracker.backend.timetable.TimetableRepository;

/** Finds the alerts to show. Sofia repeats the same alert for every line it affects; these are merged into one. */
@Component
public class Alerts {

    private record Content(String effect, Map<String, String> title, Map<String, String> text) {
    }

    private final TimetableRepository timetable;

    public Alerts(TimetableRepository timetable) {
        this.timetable = timetable;
    }

    public List<AlertView> all(LiveData live) {
        return merged(live, alert -> true);
    }

    public List<AlertView> ofLine(String routeId, LiveData live) {
        return merged(live, alert -> alert.routeIds().contains(routeId));
    }

    /** Alerts for the stop itself or for any line that serves it. */
    public List<AlertView> atStop(String code, LiveData live) {
        if (live.alerts().isEmpty()) return List.of();
        Collection<String> routeIds = timetable.routeIdsAtStop(code);
        Collection<String> stopIds = timetable.stopIds(code);
        return merged(live, alert -> alert.routeIds().stream().anyMatch(routeIds::contains)
                || alert.stopIds().stream().anyMatch(stopIds::contains));
    }

    private List<AlertView> merged(LiveData live, Predicate<ServiceAlert> wanted) {
        Map<Content, List<ServiceAlert>> byContent = new LinkedHashMap<>();
        for (ServiceAlert a : live.alerts()) {
            byContent.computeIfAbsent(new Content(a.effect(), a.title(), a.text()), c -> new ArrayList<>()).add(a);
        }
        byContent.values().removeIf(same -> same.stream().noneMatch(wanted));
        if (byContent.isEmpty()) return List.of();

        List<Line> lines = timetable.linesWithIds(byContent.values().stream().flatMap(List::stream)
                .flatMap(a -> a.routeIds().stream()).distinct().toList());
        return byContent.entrySet().stream().map(e -> new AlertView(
                e.getValue().stream().map(ServiceAlert::id).min(String::compareTo).orElseThrow(),
                e.getKey().effect(), e.getKey().title(), e.getKey().text(),
                lines.stream().filter(l -> e.getValue().stream().anyMatch(a -> a.routeIds().contains(l.routeId()))).toList()
        )).toList();
    }
}
