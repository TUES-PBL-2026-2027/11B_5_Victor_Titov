package tracker.collector.arrival;

import java.util.List;

import org.springframework.data.repository.ListCrudRepository;

public interface ArrivalObservationRepository extends ListCrudRepository<ArrivalObservation, Long> {

    List<ArrivalObservation> findTop50ByStopCodeOrderByObservedAtDesc(String stopCode);
}
