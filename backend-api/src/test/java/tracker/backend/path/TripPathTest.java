package tracker.backend.path;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import tracker.backend.path.TripPath.Placement;
import tracker.backend.timetable.Position;

/** Positions are given in metres east and north of a point in Sofia. */
class TripPathTest {

    private static Position at(double east, double north) {
        return new Position(42.7 + north / 111_200, 23.3 + east / (111_200 * Math.cos(Math.toRadians(42.7))));
    }

    private static List<Position> metres(List<Position> positions) {
        return positions.stream().map(p -> new Position(Math.round((p.lat() - 42.7) * 111_200),
                Math.round((p.lon() - 23.3) * 111_200 * Math.cos(Math.toRadians(42.7))))).toList();
    }

    /** North first, like latitude. */
    private static Position north(double north, double east) {
        return new Position(north, east);
    }

    /** East to 1000, with stops at 0, 400 and 1000. */
    private final TripPath straight = new TripPath(List.of(at(0, 0), at(1000, 0)), List.of("A", "B", "C"),
            List.of(at(0, 5), at(400, 5), at(1000, 5)));

    @Test
    void progressIsTheShareOfTheWayToTheNextStop() {
        assertThat(straight.place(at(100, 3), "B")).isEqualTo(new Placement(0.25, 90));
        assertThat(straight.place(at(700, -3), "C")).isEqualTo(new Placement(0.5, 90));
    }

    @Test
    void progressStaysBetweenItsTwoStopsWhenGpsIsSlightlyOff() {
        assertThat(straight.place(at(430, 0), "B").progress()).isEqualTo(1);
        assertThat(straight.place(at(370, 0), "C").progress()).isEqualTo(0);
    }

    @Test
    void vehicleOffItsRouteOrBeforeTheFirstStopHasNoPlace() {
        assertThat(straight.place(at(200, 49), "B")).isNotNull();
        assertThat(straight.place(at(200, 51), "B")).isNull();
        assertThat(straight.place(at(900, 0), "B")).isNull(); // far past its next stop
        assertThat(straight.place(at(0, 0), "A")).isNull();
        assertThat(straight.place(at(200, 0), "UNKNOWN")).isNull();
    }

    @Test
    void sameStreetThereAndBackIsToldApartByTheNextStop() {
        var thereAndBack = new TripPath(List.of(at(0, 0), at(1000, 0), at(0, 0)), List.of("A", "B", "END", "B2", "A2"),
                List.of(at(0, 0), at(500, 0), at(1000, 0), at(500, 0), at(0, 0)));
        assertThat(thereAndBack.place(at(250, 0), "B")).isEqualTo(new Placement(0.5, 90));
        assertThat(thereAndBack.place(at(250, 0), "A2")).isEqualTo(new Placement(0.5, 270));
        assertThat(metres(thereAndBack.simplified(2))).containsExactly(north(0, 0), north(0, 1000), north(0, 0));
    }

    @Test
    void bearingFollowsTheBend() {
        var bend = new TripPath(List.of(at(0, 0), at(0, 500), at(-500, 500)), List.of("A", "B"), List.of(at(0, 0), at(-500, 500)));
        assertThat(bend.place(at(0, 200), "B").bearing()).isZero();
        assertThat(bend.place(at(-200, 500), "B").bearing()).isEqualTo(270);
        assertThat(bend.place(at(-500, 500), "B").bearing()).isEqualTo(270); // at the very end
    }

    @Test
    void pathIsCutToItsStops() {
        var longer = new TripPath(List.of(at(-3000, 0), at(0, 0), at(0, 800), at(0, 5000)), List.of("A", "B"),
                List.of(at(-100, 0), at(0, 900)));
        assertThat(metres(longer.simplified(2))).containsExactly(north(0, -100), north(0, 0), north(900, 0));
    }

    @Test
    void simplifyingKeepsWhatIsVisible() {
        var wobbly = new TripPath(List.of(at(0, 0), at(100, 1.5), at(200, 0), at(300, 40), at(400, 0)), List.of("A", "B"),
                List.of(at(0, 0), at(400, 0)));
        assertThat(metres(wobbly.simplified(2))).containsExactly(north(0, 0), north(0, 200), north(40, 300), north(0, 400));
        assertThat(wobbly.simplified(50)).hasSize(2);
    }

    @Test
    void withoutAPathTheStopsAreConnected() {
        var path = new TripPath(List.of(), List.of("A", "B"), List.of(at(0, 0), at(0, 1000)));
        assertThat(path.place(at(0, 500), "B")).isEqualTo(new Placement(0.5, 0));
        assertThat(new TripPath(List.of(), List.of("A"), List.of(at(0, 0))).simplified(2)).isNotEmpty();
    }

    @Test
    void repeatedPointsDoNotMatter() {
        List<Position> doubled = Stream.of(at(0, 0), at(500, 0), at(1000, 0)).flatMap(p -> Stream.of(p, p)).toList();
        var path = new TripPath(doubled, List.of("A", "B"), List.of(at(0, 0), at(1000, 0)));
        assertThat(path.place(at(500, 0), "B")).isEqualTo(new Placement(0.5, 90));
    }
}
