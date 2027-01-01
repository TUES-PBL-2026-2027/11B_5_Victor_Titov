package tracker.backend.timetable;

/** Metro has no live data and never will be adjusted for traffic. */
public enum TransportType {
    TRAM, METRO, BUS, TROLLEYBUS, OTHER;

    static TransportType ofGtfs(int routeType) {
        return switch (routeType) {
            case 0 -> TRAM;
            case 1 -> METRO;
            case 3 -> BUS;
            case 11 -> TROLLEYBUS;
            default -> OTHER;
        };
    }
}
