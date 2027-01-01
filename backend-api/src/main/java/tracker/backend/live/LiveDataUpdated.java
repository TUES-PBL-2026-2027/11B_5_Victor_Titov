package tracker.backend.live;

/** Published after every download of the live data, also after a failed one: arrivals get closer either way. */
public record LiveDataUpdated() {
}
