package tracker.collector.arrival;

import java.time.OffsetDateTime;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import tracker.collector.serviceday.DayType;

/**
 * Which stored arrivals to return. A null value means "no filter": no {@code from} starts at the
 * first arrival, no {@code to} runs up to now.
 *
 * @param lineId   only this line
 * @param stopCode only this stop
 * @param from     arrived at or after (inclusive)
 * @param to       arrived before (exclusive)
 * @param dayType  only service days that ran this timetable
 * @param summer   only days in (true) or outside (false) the summer timetable period
 * @param limit    page size: at most this many arrivals per response
 */
public record ArrivalQuery(
        Short lineId,
        Short stopCode,
        OffsetDateTime from,
        OffsetDateTime to,
        DayType dayType,
        Boolean summer,
        int limit) {

    public static final int DEFAULT_LIMIT = 10_000;
    public static final int MAX_LIMIT = 50_000;

    /** From request parameters; anything invalid is answered with 400 Bad Request and the reason. */
    public static ArrivalQuery fromRequest(Short lineId, Short stopCode, OffsetDateTime from, OffsetDateTime to,
                                           String dayType, Boolean summer, Integer limit) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw badRequest("from must be before to");
        }
        int pageSize = limit == null ? DEFAULT_LIMIT : limit;
        if (pageSize < 1 || pageSize > MAX_LIMIT) {
            throw badRequest("limit must be between 1 and " + MAX_LIMIT);
        }
        try {
            return new ArrivalQuery(lineId, stopCode, from, to, DayType.parse(dayType), summer, pageSize);
        } catch (IllegalArgumentException e) {
            throw badRequest(e.getMessage());
        }
    }

    /** The same query, starting at {@code newFrom}: for the next page. */
    public ArrivalQuery startingAt(OffsetDateTime newFrom) {
        return new ArrivalQuery(lineId, stopCode, newFrom, to, dayType, summer, limit);
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
