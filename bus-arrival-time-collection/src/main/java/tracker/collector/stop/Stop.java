package tracker.collector.stop;

/** A stop as passengers know it: the 4-digit code on the sign (shared by its bus, tram and trolleybus platforms). */
public record Stop(short code, String name) {
}
