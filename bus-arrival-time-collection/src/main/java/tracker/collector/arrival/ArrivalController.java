package tracker.collector.arrival;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stops")
public class ArrivalController {

    private final ArrivalObservationRepository repository;

    public ArrivalController(ArrivalObservationRepository repository) {
        this.repository = repository;
    }

    /** Latest observations collected for a stop, newest first. */
    @GetMapping("/{stopCode}/arrivals")
    public List<ArrivalObservation> arrivals(@PathVariable String stopCode) {
        return repository.findTop50ByStopCodeOrderByObservedAtDesc(stopCode);
    }
}
