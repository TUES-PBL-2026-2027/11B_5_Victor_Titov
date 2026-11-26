package tracker.collector.transitapi;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import tracker.collector.arrival.Arrival;
import tracker.collector.arrival.ArrivalRepository;
import tracker.collector.line.LineRepository;

/** Periodically polls the transit API and stores detected arrivals. */
@Component
@ConditionalOnProperty(name = "transit-api.collector-enabled", havingValue = "true")
public class ArrivalCollector {

    private static final Logger log = LoggerFactory.getLogger(ArrivalCollector.class);

    private final TransitApiClient client;
    private final TransitApiProperties properties;
    private final LineRepository lines;
    private final ArrivalRepository arrivals;

    public ArrivalCollector(TransitApiClient client, TransitApiProperties properties,
                            LineRepository lines, ArrivalRepository arrivals) {
        this.client = client;
        this.properties = properties;
        this.lines = lines;
        this.arrivals = arrivals;
    }

    @Scheduled(fixedDelayString = "${transit-api.poll-interval}")
    public void collect() {
        for (short stopCode : properties.stopCodes()) {
            try {
                var detected = client.fetchArrivals(stopCode).stream()
                        .map(d -> new Arrival(lines.idFor(d.type(), d.line()), stopCode, d.arrivedAt()))
                        .toList();
                arrivals.saveAll(detected);
                log.info("Stored {} arrivals for stop {}", detected.size(), stopCode);
            } catch (Exception e) {
                log.warn("Failed to collect arrivals for stop {}: {}", stopCode, e.getMessage());
            }
        }
    }
}
