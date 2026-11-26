package tracker.collector.gtfs.schedule;

/**
 * A line as listed in routes.txt.
 *
 * @param routeId   stable id used by the realtime feeds, e.g. {@code A4}, {@code TB2}, {@code TM29}
 * @param shortName name shown to passengers, e.g. {@code 11}, {@code X43}, {@code 6TM} (may mix Latin and Cyrillic)
 * @param routeType GTFS route type: 0 tram, 1 metro, 3 bus, 11 trolleybus
 * @param color     hex colour without '#', may be empty
 */
public record GtfsRoute(String routeId, String shortName, String longName, int routeType, String color) {

    public static final int TRAM = 0;
    public static final int METRO = 1;
    public static final int BUS = 3;
    public static final int TROLLEYBUS = 11;
}
