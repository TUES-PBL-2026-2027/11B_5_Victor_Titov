package tracker.collector.line;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tracker.collector.arrival.Arrival;
import tracker.collector.arrival.ArrivalRepository;

class LineControllerTest {

    private final LineRepository lines = mock(LineRepository.class);
    private final ArrivalRepository arrivals = mock(ArrivalRepository.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new LineController(lines, arrivals)).build();

    @Test
    void listsLines() throws Exception {
        when(lines.findAll()).thenReturn(List.of(
                new Line((short) 1, "A4", TransportType.BUS, "11"),
                new Line((short) 2, "TM29", TransportType.TRAM, "11")));
        mvc.perform(get("/api/lines"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].routeId").value("A4"))
                .andExpect(jsonPath("$[0].transportType").value("BUS"))
                .andExpect(jsonPath("$[1].name").value("11"));
    }

    @Test
    void arrivalsForARange() throws Exception {
        var from = OffsetDateTime.parse("2026-11-27T08:00:00Z");
        var to = OffsetDateTime.parse("2026-11-27T09:00:00Z");
        when(arrivals.findByLine((short) 7, from, to)).thenReturn(List.of(
                new Arrival((short) 7, (short) 328, (short) 120, (short) 2013, from.plusMinutes(5)),
                new Arrival((short) 7, (short) 2193, null, null, from.plusMinutes(9))));
        mvc.perform(get("/api/lines/7/arrivals").param("from", "2026-11-27T08:00:00Z").param("to", "2026-11-27T09:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].stopCode").value(328))
                .andExpect(jsonPath("$[0].delaySeconds").value(120))
                .andExpect(jsonPath("$[0].vehicleNo").value(2013))
                .andExpect(jsonPath("$[1].delaySeconds").doesNotExist());
    }

    @Test
    void arrivalsDefaultToTheLast24Hours() throws Exception {
        mvc.perform(get("/api/lines/7/arrivals")).andExpect(status().isOk());
        var from = ArgumentCaptor.forClass(OffsetDateTime.class);
        var to = ArgumentCaptor.forClass(OffsetDateTime.class);
        verify(arrivals).findByLine(eq((short) 7), from.capture(), to.capture());
        assertThat(Duration.between(from.getValue(), to.getValue())).isEqualTo(Duration.ofDays(1));
        assertThat(Duration.between(to.getValue(), OffsetDateTime.now(ZoneOffset.UTC)).abs()).isLessThan(Duration.ofMinutes(1));
    }

    @Test
    void badLineIdIsABadRequest() throws Exception {
        mvc.perform(get("/api/lines/abc/arrivals")).andExpect(status().isBadRequest());
        verify(arrivals, org.mockito.Mockito.never()).findByLine(any(Short.class), any(), any());
    }
}
