package tracker.backend.vehicle;

import java.util.Optional;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import tracker.backend.stream.LiveStreams;

@RestController
@RequestMapping("/api/vehicles")
class VehicleController {

    private final Vehicles vehicles;
    private final LiveStreams streams;

    VehicleController(Vehicles vehicles, LiveStreams streams) {
        this.vehicles = vehicles;
        this.streams = streams;
    }

    @GetMapping
    VehiclesView vehicles() {
        return vehicles.all();
    }

    /** The same as {@link #vehicles}, sent again after every download of the live data. */
    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream() {
        return streams.open("vehicles", () -> Optional.of(vehicles.all())).orElseThrow();
    }
}
