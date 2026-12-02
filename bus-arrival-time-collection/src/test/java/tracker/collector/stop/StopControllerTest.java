package tracker.collector.stop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tracker.collector.arrival.ArrivalPage;
import tracker.collector.arrival.ArrivalQuery;
import tracker.collector.arrival.ArrivalRepository;
import tracker.collector.serviceday.DayType;

class StopControllerTest {

    private final StopRepository stops = mock(StopRepository.class);
    private final ArrivalRepository arrivals = mock(ArrivalRepository.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new StopController(stops, arrivals)).build();

    @BeforeEach
    void stop6264Exists() {
        when(stops.exists((short) 6264)).thenReturn(true);
        when(arrivals.findPage(any())).thenReturn(new ArrivalPage(List.of(), null));
    }

    @Test
    void listsStops() throws Exception {
        when(stops.findAll()).thenReturn(List.of(new Stop((short) 6264, "УЛ. БИСТРИШКО ШОСЕ")));
        mvc.perform(get("/api/stops"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value(6264))
                .andExpect(jsonPath("$[0].name").value("УЛ. БИСТРИШКО ШОСЕ"));
    }

    @Test
    void stopHistoryWithFilters() throws Exception {
        mvc.perform(get("/api/stops/6264/arrivals").param("dayType", "WEEKDAY").param("summer", "true").param("line", "78"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.arrivals").isEmpty())
                .andExpect(jsonPath("$.nextFrom").doesNotExist());
        var query = ArgumentCaptor.forClass(ArrivalQuery.class);
        verify(arrivals).findPage(query.capture());
        assertThat(query.getValue()).isEqualTo(new ArrivalQuery((short) 78, (short) 6264, null, null,
                DayType.WEEKDAY, true, ArrivalQuery.DEFAULT_LIMIT));
    }

    @Test
    void unknownStopIsNotFoundAndBadFilterIsRefused() throws Exception {
        mvc.perform(get("/api/stops/9999/arrivals")).andExpect(status().isNotFound());
        mvc.perform(get("/api/stops/6264/arrivals").param("dayType", "sunday")).andExpect(status().isBadRequest());
        verify(arrivals, never()).findPage(any());
    }
}
