package tracker.backend.line;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import tracker.backend.stream.LiveStreams;
import tracker.backend.timetable.Line;
import tracker.backend.timetable.TimetableRepository;

@RestController
@RequestMapping("/api/lines")
class LineController {

    private final TimetableRepository timetable;
    private final LineViews views;
    private final LiveStreams streams;

    LineController(TimetableRepository timetable, LineViews views, LiveStreams streams) {
        this.timetable = timetable;
        this.views = views;
        this.streams = streams;
    }

    @GetMapping
    List<Line> lines() {
        return timetable.lines();
    }

    @GetMapping("/{routeId}")
    LineView line(@PathVariable String routeId, @RequestParam(defaultValue = "0") int dir,
                  @RequestParam(required = false) String stop) {
        return views.find(routeId, dir, stop).orElseThrow(() -> notFound(routeId, dir));
    }

    /** The same as {@link #line}, sent again after every download of the live data. */
    @GetMapping(path = "/{routeId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@PathVariable String routeId, @RequestParam(defaultValue = "0") int dir,
                      @RequestParam(required = false) String stop) {
        return streams.open("line " + routeId + " " + dir + " " + stop, () -> views.find(routeId, dir, stop))
                .orElseThrow(() -> notFound(routeId, dir));
    }

    private static ResponseStatusException notFound(String routeId, int dir) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No line " + routeId + " with trips in direction " + dir);
    }
}
