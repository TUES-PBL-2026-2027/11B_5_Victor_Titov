package tracker.collector.line;

import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import tracker.collector.arrival.ArrivalPage;
import tracker.collector.arrival.ArrivalQuery;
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

    /**
     * A line's arrival history at all its stops, oldest first and in pages: without {@code from} and
     * {@code to} it covers everything stored. Follow {@code nextFrom} for the next page.
     *
     * @param dayType WEEKDAY or WEEKEND: only days that ran that timetable (holidays run the weekend one)
     * @param summer  true or false: only days in or outside the summer timetable period
     * @param stop    only this stop code
     */
    @GetMapping("/{lineId}/arrivals")
    public ArrivalPage arrivals(
            @PathVariable short lineId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) String dayType,
            @RequestParam(required = false) Boolean summer,
            @RequestParam(required = false) Short stop,
            @RequestParam(required = false) Integer limit) {
        ArrivalQuery query = ArrivalQuery.fromRequest(lineId, stop, from, to, dayType, summer, limit);
        if (!lines.exists(lineId)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No line with id " + lineId);
        return arrivals.findPage(query);
    }
}
