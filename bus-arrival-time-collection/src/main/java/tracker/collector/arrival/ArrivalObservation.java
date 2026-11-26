package tracker.collector.arrival;

import java.time.OffsetDateTime;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Table;

@Table("arrival_observation")
public record ArrivalObservation(
        @Id Long id,
        String stopCode,
        String line,
        OffsetDateTime expectedAt,
        OffsetDateTime observedAt) {

    public static ArrivalObservation of(String stopCode, String line, OffsetDateTime expectedAt) {
        return new ArrivalObservation(null, stopCode, line, expectedAt, OffsetDateTime.now());
    }
}
