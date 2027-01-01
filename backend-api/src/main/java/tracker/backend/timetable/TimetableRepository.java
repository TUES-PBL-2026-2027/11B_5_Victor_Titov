package tracker.backend.timetable;

import java.util.Collection;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads the timetable from the database. */
@Repository
public class TimetableRepository {

    private final JdbcClient jdbc;

    public TimetableRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** How many of these trips are not in the timetable. */
    public int countUnknownTrips(Collection<String> tripIds) {
        return jdbc.sql("""
                        SELECT count(*) FROM unnest(CAST(:ids AS text[])) AS id
                        WHERE NOT EXISTS (SELECT FROM trip WHERE trip_id = id)
                        """)
                .param("ids", tripIds.toArray(String[]::new))
                .query(Integer.class).single();
    }
}
