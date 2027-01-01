package tracker.backend.line;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import tracker.backend.timetable.Line;
import tracker.backend.timetable.TimetableRepository;

@RestController
@RequestMapping("/api/lines")
class LineController {

    private final TimetableRepository timetable;
    private final LineViews views;

    LineController(TimetableRepository timetable, LineViews views) {
        this.timetable = timetable;
        this.views = views;
    }

    @GetMapping
    List<Line> lines() {
        return timetable.lines();
    }

    @GetMapping("/{routeId}")
    LineView line(@PathVariable String routeId, @RequestParam(defaultValue = "0") int dir,
                  @RequestParam(required = false) String stop) {
        return views.find(routeId, dir, stop).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "No line " + routeId + " with trips in direction " + dir));
    }
}
