package tracker.backend.path;

import java.time.Duration;
import java.util.List;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Routes change at most daily, so browsers may keep them for an hour. */
@RestController
class PathController {

    private static final CacheControl AN_HOUR = CacheControl.maxAge(Duration.ofHours(1)).cachePublic();

    private final LinePaths paths;

    PathController(LinePaths paths) {
        this.paths = paths;
    }

    @GetMapping("/api/paths")
    ResponseEntity<List<LinePath>> all() {
        return ResponseEntity.ok().cacheControl(AN_HOUR).body(paths.all());
    }

    @GetMapping("/api/lines/{routeId}/path")
    ResponseEntity<LinePath> line(@PathVariable String routeId, @RequestParam(defaultValue = "0") int dir,
                                  @RequestParam(required = false) String stop) {
        return paths.find(routeId, dir, stop).map(p -> ResponseEntity.ok().cacheControl(AN_HOUR).body(p))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No line " + routeId + " with trips in direction " + dir));
    }
}
