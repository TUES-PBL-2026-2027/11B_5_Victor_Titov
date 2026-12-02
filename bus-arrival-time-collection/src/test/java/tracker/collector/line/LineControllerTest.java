package tracker.collector.line;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tracker.collector.arrival.ArrivalPage;
import tracker.collector.arrival.ArrivalQuery;
import tracker.collector.arrival.ArrivalRepository;
import tracker.collector.arrival.RecordedArrival;
import tracker.collector.serviceday.DayType;

class LineControllerTest {

    private final LineRepository lines = mock(LineRepository.class);
    private final ArrivalRepository arrivals = mock(ArrivalRepository.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new LineController(lines, arrivals)).build();

    @BeforeEach
    void line7Exists() {
        when(lines.exists((short) 7)).thenReturn(true);
        when(arrivals.findPage(any())).thenReturn(new ArrivalPage(List.of(), null));
    }

    private ArrivalQuery askedFor() {
        var query = ArgumentCaptor.forClass(ArrivalQuery.class);
        verify(arrivals).findPage(query.capture());
        return query.getValue();
    }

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
    void arrivalsComeAsAPageWithTheDaysTimetable() throws Exception {
        var t = OffsetDateTime.parse("2026-11-27T08:05:00Z");
        when(arrivals.findPage(any())).thenReturn(new ArrivalPage(List.of(
                new RecordedArrival((short) 7, (short) 328, (short) 120, (short) 2013, t, DayType.WEEKDAY, false),
                new RecordedArrival((short) 7, (short) 2193, null, null, t.plusMinutes(4), DayType.WEEKDAY, false)),
                t.plusMinutes(9)));
        mvc.perform(get("/api/lines/7/arrivals"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.arrivals[0].stopCode").value(328))
                .andExpect(jsonPath("$.arrivals[0].delaySeconds").value(120))
                .andExpect(jsonPath("$.arrivals[0].vehicleNo").value(2013))
                .andExpect(jsonPath("$.arrivals[0].dayType").value("WEEKDAY"))
                .andExpect(jsonPath("$.arrivals[0].summer").value(false))
                .andExpect(jsonPath("$.arrivals[1].delaySeconds").doesNotExist())
                .andExpect(jsonPath("$.nextFrom").value("2026-11-27T08:14:00Z"));
    }

    @Test
    void withoutParametersTheWholeHistoryIsAskedForInDefaultPages() throws Exception {
        mvc.perform(get("/api/lines/7/arrivals")).andExpect(status().isOk());
        assertThat(askedFor()).isEqualTo(new ArrivalQuery((short) 7, null, null, null, null, null, ArrivalQuery.DEFAULT_LIMIT));
    }

    @Test
    void filtersArePassedOn() throws Exception {
        mvc.perform(get("/api/lines/7/arrivals")
                        .param("from", "2026-11-27T08:00:00Z").param("to", "2026-11-28T08:00:00+02:00")
                        .param("dayType", "weekend").param("summer", "false").param("stop", "6264").param("limit", "500"))
                .andExpect(status().isOk());
        assertThat(askedFor()).isEqualTo(new ArrivalQuery((short) 7, (short) 6264,
                OffsetDateTime.parse("2026-11-27T08:00:00Z"), OffsetDateTime.parse("2026-11-28T08:00:00+02:00"),
                DayType.WEEKEND, false, 500));
    }

    @Test
    void invalidRequestsAreRefused() throws Exception {
        mvc.perform(get("/api/lines/abc/arrivals")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/lines/7/arrivals").param("dayType", "holiday")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/lines/7/arrivals").param("summer", "maybe")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/lines/7/arrivals").param("limit", "0")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/lines/7/arrivals").param("limit", "50001")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/lines/7/arrivals").param("from", "2026-11-28T00:00:00Z").param("to", "2026-11-27T00:00:00Z"))
                .andExpect(status().isBadRequest());
        verify(arrivals, never()).findPage(any());
    }

    @Test
    void unknownLineIsNotFound() throws Exception {
        mvc.perform(get("/api/lines/8/arrivals")).andExpect(status().isNotFound());
        verify(arrivals, never()).findPage(any());
    }
}
