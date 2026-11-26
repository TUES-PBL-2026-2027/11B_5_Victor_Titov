package tracker.collector.line;

import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import tracker.collector.arrival.Arrival;
import tracker.collector.arrival.ArrivalRepository;

@RestController
@RequestMapping("/api/lines")
public class LineController {

    private final LineRepository lines;
    private final ArrivalRepository arrivals;

    public LineController(LineRepository lines, ArrivalRepository arrivals) {
        this.lines = lines;
        this.arrivals = arrivals;
    }

    @GetMapping
    public List<Line> all() {
        return lines.findAll();
    }

    /** Arrival history for a line. Defaults to the last 24 hours. */
    @GetMapping("/{lineId}/arrivals")
    public List<Arrival> arrivals(
            @PathVariable short lineId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        OffsetDateTime end = to != null ? to : OffsetDateTime.now();
        OffsetDateTime start = from != null ? from : end.minusDays(1);
        return arrivals.findByLine(lineId, start, end);
    }
}
