package tracker.collector.gtfs.schedule;

/**
 * A row of stops.txt.
 *
 * @param stopId        id used by the realtime feeds, e.g. {@code A0328}; the same place has
 *                      separate ids per mode ({@code A0328}, {@code TB0328})
 * @param code          code shown on the stop, e.g. {@code 0328}; empty for station entrances etc.
 * @param latitude      NaN if not given (allowed for station nodes and boarding areas)
 * @param locationType  0 stop/platform, 1 station, 2 entrance, 3 generic node, 4 boarding area
 * @param parentStation stop_id of the containing station, or empty
 */
public record GtfsStop(
        String stopId,
        String code,
        String name,
        double latitude,
        double longitude,
        int locationType,
        String parentStation) {
}
