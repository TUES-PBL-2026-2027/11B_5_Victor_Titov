package tracker.collector.gtfs;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.web.client.RestClient;

import tracker.collector.gtfs.realtime.GtfsRealtimeClient;
import tracker.collector.gtfs.schedule.GtfsRoute;
import tracker.collector.gtfs.schedule.GtfsScheduleClient;

/**
 * Downloads the real Sofia feeds and prints what they contain. Skipped unless enabled:
 * <pre>GTFS_LIVE=true ./mvnw test -Dtest=GtfsLiveFeedsTest</pre>
 */
@EnabledIfEnvironmentVariable(named = "GTFS_LIVE", matches = "true")
class GtfsLiveFeedsTest {

    private static final GtfsProperties PROPERTIES = new GtfsProperties("https://gtfs.sofiatraffic.bg/api/v1",
            Duration.ofSeconds(10), Duration.ofSeconds(60), Duration.ofMinutes(5));

    private final GtfsRealtimeClient realtime = new GtfsRealtimeClient(
            GtfsClientConfig.createRestClient(RestClient.builder(), PROPERTIES, PROPERTIES.readTimeout()));
    private final GtfsScheduleClient schedule = new GtfsScheduleClient(
            GtfsClientConfig.createRestClient(RestClient.builder(), PROPERTIES, PROPERTIES.staticReadTimeout()));

    @Test
    void tripUpdates() {
        var feed = realtime.fetchTripUpdates();
        var trips = feed.entities();
        System.out.printf("%n== trip-updates: %d trips, feed generated %s (%s ago)%n",
                trips.size(), feed.timestamp(), age(feed.timestamp()));
        System.out.println("   trips by mode: " + countBy(trips, t -> mode(t.routeId())));
        System.out.println("   upcoming stop predictions: " + trips.stream().mapToInt(t -> t.stops().size()).sum());
        trips.stream().filter(t -> t.stops().size() >= 3).findFirst().ifPresent(t ->
                System.out.printf("   example: trip %s on route %s, next stops %s%n", t.tripId(), t.routeId(), t.stops().subList(0, 3)));
        assertThat(trips).isNotEmpty();
        assertThat(age(feed.timestamp())).isLessThan(Duration.ofMinutes(5));
    }

    @Test
    void vehiclePositions() {
        var feed = realtime.fetchVehiclePositions();
        var vehicles = feed.entities();
        System.out.printf("%n== vehicle-positions: %d vehicles, feed generated %s%n", vehicles.size(), feed.timestamp());
        System.out.println("   by mode: " + countBy(vehicles, v -> mode(v.routeId())));
        System.out.println("   congestion: " + countBy(vehicles, v -> v.congestionLevel().name()));
        System.out.println("   occupancy: " + countBy(vehicles, v -> v.occupancyStatus().name()));
        vehicles.stream().max(Comparator.comparing(v -> v.speed())).ifPresent(v -> System.out.println("   fastest: " + v));
        assertThat(vehicles).isNotEmpty();
    }

    @Test
    void alerts() {
        var alerts = realtime.fetchAlerts().entities();
        System.out.printf("%n== alerts: %d%n", alerts.size());
        System.out.println("   by effect: " + countBy(alerts, a -> a.effect().name()));
        alerts.stream().limit(3).forEach(a -> System.out.printf("   %s on %s: %.110s…%n", a.effect(), a.routeIds(),
                a.description().getOrDefault("en", "").replaceAll("<[^>]+>|&nbsp;", " ").strip()));
    }

    @Test
    void schedule() {
        long start = System.nanoTime();
        var s = schedule.fetch();
        System.out.printf("%n== static schedule (%d ms): version %s, valid %s to %s%n",
                (System.nanoTime() - start) / 1_000_000, s.feedInfo().version(), s.feedInfo().startDate(), s.feedInfo().endDate());
        System.out.println("   routes by type: " + countBy(s.routes(), r -> switch (r.routeType()) {
            case GtfsRoute.TRAM -> "tram"; case GtfsRoute.METRO -> "metro";
            case GtfsRoute.BUS -> "bus"; case GtfsRoute.TROLLEYBUS -> "trolleybus"; default -> "type " + r.routeType();
        }));
        System.out.println("   stops: " + s.stops().size() + ", with a code: " + s.stops().stream().filter(st -> !st.code().isEmpty()).count());
        System.out.println("   timetabled trips: " + s.timetable().tripCount() + ", time zone " + s.timezone());
        System.out.println("   line 11: " + s.routes().stream().filter(r -> r.shortName().equals("11")).toList());
        assertThat(s.routes()).extracting(GtfsRoute::routeType).contains(GtfsRoute.BUS, GtfsRoute.TRAM, GtfsRoute.TROLLEYBUS);
        assertThat(s.timetable().tripCount()).isPositive();
    }

    private static String mode(String routeId) {
        return routeId.replaceAll("\\d.*", "");
    }

    private static Duration age(Instant t) {
        return Duration.between(t, Instant.now());
    }

    private static <T> Map<String, Long> countBy(java.util.List<T> items, Function<T, String> key) {
        return items.stream().collect(Collectors.groupingBy(key, TreeMap::new, Collectors.counting()));
    }
}
