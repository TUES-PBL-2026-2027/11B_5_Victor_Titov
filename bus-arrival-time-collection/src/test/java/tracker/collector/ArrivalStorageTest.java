package tracker.collector;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import tracker.collector.arrival.Arrival;
import tracker.collector.arrival.ArrivalRepository;
import tracker.collector.line.LineRepository;
import tracker.collector.line.TransportType;

/** Runs against a real TimescaleDB in Docker, with the Flyway migrations applied. */
@SpringBootTest
@Testcontainers
class ArrivalStorageTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer db = new PostgreSQLContainer(
            DockerImageName.parse("timescale/timescaledb:2.32.1-pg18").asCompatibleSubstituteFor("postgres"));

    @Autowired LineRepository lines;
    @Autowired ArrivalRepository arrivals;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE arrival").update();
    }

    @Test
    void lineIdsAreStableAndDistinguishTransportType() {
        short bus = lines.idFor(TransportType.BUS, "X10");
        assertThat(lines.idFor(TransportType.BUS, "X10")).isEqualTo(bus);
        assertThat(lines.idFor(TransportType.TRAM, "X10")).isNotEqualTo(bus);
    }

    @Test
    void lineHistoryWorksAcrossCompressedAndRecentChunks() {
        short line94 = lines.idFor(TransportType.BUS, "94");
        short line280 = lines.idFor(TransportType.BUS, "280");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).withNano(0);

        // 5 days of arrivals for two lines, one per hour per line
        List<Arrival> all = new ArrayList<>();
        for (int h = 0; h < 5 * 24; h++) {
            all.add(new Arrival(line94, (short) 12, now.minusHours(h)));
            all.add(new Arrival(line280, (short) 2193, now.minusHours(h)));
        }
        arrivals.saveAll(all);

        // Compress everything older than 2 days, as the background policy would
        int compressed = jdbc.sql("SELECT count(compress_chunk(c)) FROM show_chunks('arrival', older_than => INTERVAL '2 days') c")
                .query(Integer.class).single();
        assertThat(compressed).isPositive();

        // Re-inserting existing arrivals (including ones in compressed chunks) is skipped
        arrivals.saveAll(all);

        List<Arrival> history = arrivals.findByLine(line94, now.minusDays(5), now.plusSeconds(1));
        assertThat(history).hasSize(5 * 24)
                .allMatch(a -> a.lineId() == line94 && a.stopCode() == 12)
                .isSortedAccordingTo((a, b) -> a.arrivedAt().compareTo(b.arrivedAt()));
        assertThat(history.getFirst().arrivedAt().toInstant()).isEqualTo(now.minusHours(5 * 24 - 1).toInstant());
    }
}
