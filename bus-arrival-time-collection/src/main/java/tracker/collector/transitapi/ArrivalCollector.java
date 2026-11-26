package tracker.collector.transitapi;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import tracker.collector.arrival.ArrivalObservation;
import tracker.collector.arrival.ArrivalObservationRepository;

/** Periodically polls the transit API and stores what it reports. */
@Component
@ConditionalOnProperty(name = "transit-api.collector-enabled", havingValue = "true")
public class ArrivalCollector {

    private static final Logger log = LoggerFactory.getLogger(ArrivalCollector.class);

    private final TransitApiClient client;
    private final TransitApiProperties properties;
    private final ArrivalObservationRepository repository;

    public ArrivalCollector(TransitApiClient client, TransitApiProperties properties,
                            ArrivalObservationRepository repository) {
        this.client = client;
        this.properties = properties;
        this.repository = repository;
    }

    @Scheduled(fixedDelayString = "${transit-api.poll-interval}")
    public void collect() {
        for (String stopCode : properties.stopCodes()) {
            try {
                var observations = client.fetchArrivals(stopCode).stream()
                        .map(a -> ArrivalObservation.of(stopCode, a.line(), a.expectedAt()))
                        .toList();
                repository.saveAll(observations);
                log.info("Stored {} arrivals for stop {}", observations.size(), stopCode);
            } catch (Exception e) {
                log.warn("Failed to collect arrivals for stop {}: {}", stopCode, e.getMessage());
            }
        }
    }
}
