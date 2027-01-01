package tracker.backend.timetable;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tracker.backend.timetable.Directions.Pattern;
import tracker.backend.timetable.Directions.Position;

/** Stops a1..a6 lie west to east, and b1..b6 are across the street from them. */
class DirectionsTest {

    private final Map<String, Position> stops = new HashMap<>();
    private final Map<Pattern, Integer> trips = new LinkedHashMap<>();

    DirectionsTest() {
        for (int i = 1; i <= 6; i++) {
            stops.put("a" + i, new Position(42.7000, 23.30 + i * 0.01));
            stops.put("b" + i, new Position(42.7002, 23.30 + i * 0.01));
        }
    }

    private Pattern trips(int count, String... stopIds) {
        var pattern = new Pattern("R", List.of(stopIds));
        trips.put(pattern, count);
        return pattern;
    }

    private Map<Pattern, Integer> directions() {
        return Directions.assign(trips, stops);
    }

    @Test
    void wayBackUsesTheStopsAcrossTheStreet() {
        Pattern there = trips(10, "a1", "a2", "a3", "a4");
        Pattern back = trips(10, "b4", "b3", "b2", "b1");
        assertThat(directions()).containsEntry(there, 0).containsEntry(back, 1);
    }

    @Test
    void bothWaysCanShareStops() { // lines 28, 103, 150, 190, N4: some hops are even the same both ways
        Pattern there = trips(10, "a1", "a2", "a3", "a4", "a5", "a6");
        Pattern back = trips(9, "b6", "b5", "a3", "a4", "b2", "b1");
        assertThat(directions()).containsEntry(there, 0).containsEntry(back, 1);
    }

    @Test
    void shortAndLongVariantsFollowTheMainRoute() {
        Pattern main = trips(10, "a2", "a3", "a4");
        trips(10, "b4", "b3", "b2");
        Pattern longer = trips(2, "a1", "a2", "a3", "a4", "a5");
        Pattern shortBack = trips(1, "b3", "b2");
        assertThat(directions()).containsEntry(main, 0).containsEntry(longer, 0).containsEntry(shortBack, 1);
    }

    @Test
    void depotRunsBeyondTheEndOfTheLineGoByTheirHeading() { // trams 21 and 22
        Pattern main = trips(10, "a1", "a2", "a3");
        trips(10, "b3", "b2", "b1");
        Pattern toDepot = trips(1, "a4", "a5", "a6");
        Pattern fromDepot = trips(1, "b6", "b5", "b4");
        assertThat(directions()).containsEntry(main, 0).containsEntry(toDepot, 0).containsEntry(fromDepot, 1);
    }

    @Test
    void circularLineHasOneDirection() { // lines 180, 182, 802, 806
        stops.put("north", new Position(42.75, 23.33));
        Pattern loop = trips(10, "a1", "a3", "north", "a1");
        assertThat(directions()).containsExactly(Map.entry(loop, 0));
    }

    @Test
    void directionNumbersDoNotDependOnWhichWayHasMoreTrips() {
        Pattern there = trips(10, "a1", "a2", "a3");
        Pattern back = trips(11, "b3", "b2", "b1");
        assertThat(directions()).containsEntry(there, 0).containsEntry(back, 1);
        trips(12, "a1", "a2", "a3");
        assertThat(directions()).containsEntry(there, 0).containsEntry(back, 1);
    }

    @Test
    void linesAreIndependent() {
        Pattern r = trips(10, "a1", "a2", "a3");
        Pattern other = new Pattern("Q", List.of("b3", "b2", "b1"));
        trips.put(other, 5);
        assertThat(directions()).containsEntry(r, 0).containsEntry(other, 0);
    }
}
