package tracker.backend.stop;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import tracker.backend.stream.LiveStreams;
import tracker.backend.timetable.Stop;
import tracker.backend.timetable.TimetableRepository;

@RestController
@RequestMapping("/api/stops")
class StopController {

    private final TimetableRepository timetable;
    private final StopViews views;
    private final LiveStreams streams;

    StopController(TimetableRepository timetable, StopViews views, LiveStreams streams) {
        this.timetable = timetable;
        this.views = views;
        this.streams = streams;
    }

    @GetMapping
    List<Stop> stops() {
        return timetable.stops();
    }

    @GetMapping("/{code}/arrivals")
    StopView arrivals(@PathVariable String code) {
        return views.find(code).orElseThrow(() -> notFound(code));
    }

    /** The same as {@link #arrivals}, sent again after every download of the live data. */
    @GetMapping(path = "/{code}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@PathVariable String code) {
        return streams.open("stop " + code, () -> views.find(code)).orElseThrow(() -> notFound(code));
    }

    private static ResponseStatusException notFound(String code) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No stop with code " + code);
    }
}
