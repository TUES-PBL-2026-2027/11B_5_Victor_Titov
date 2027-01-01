package tracker.collector.stop;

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
@RequestMapping("/api/stops")
public class StopController {

    private final StopRepository stops;
    private final ArrivalRepository arrivals;

    public StopController(StopRepository stops, ArrivalRepository arrivals) {
        this.stops = stops;
        this.arrivals = arrivals;
    }

    @GetMapping
    public List<Stop> all() {
        return stops.findAll();
    }

    /**
     * A stop's arrival history for all lines, oldest first and in pages: without {@code from} and
     * {@code to} it covers everything stored. Follow {@code nextFrom} for the next page.
     *
     * @param dayType WEEKDAY or WEEKEND: only days that ran that timetable (holidays run the weekend one)
     * @param summer  true or false: only days in or outside the summer timetable period
     * @param line    only this line id (from /api/lines)
     */
    @GetMapping("/{code}/arrivals")
    public ArrivalPage arrivals(
            @PathVariable short code,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) String dayType,
            @RequestParam(required = false) Boolean summer,
            @RequestParam(required = false) Short line,
            @RequestParam(required = false) Integer limit) {
        ArrivalQuery query = ArrivalQuery.fromRequest(line, code, from, to, dayType, summer, limit);
        if (!stops.exists(code)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No stop with code " + code);
        return arrivals.findPage(query);
    }
}
