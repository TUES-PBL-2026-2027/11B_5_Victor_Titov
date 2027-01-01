package tracker.backend.stop;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import tracker.backend.timetable.Stop;
import tracker.backend.timetable.TimetableRepository;

@RestController
@RequestMapping("/api/stops")
class StopController {

    private final TimetableRepository timetable;
    private final StopViews views;

    StopController(TimetableRepository timetable, StopViews views) {
        this.timetable = timetable;
        this.views = views;
    }

    @GetMapping
    List<Stop> stops() {
        return timetable.stops();
    }

    @GetMapping("/{code}/arrivals")
    StopView arrivals(@PathVariable String code) {
        return views.find(code)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No stop with code " + code));
    }
}
