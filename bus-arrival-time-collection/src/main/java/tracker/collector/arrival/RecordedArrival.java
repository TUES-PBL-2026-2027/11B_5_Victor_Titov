package tracker.collector.arrival;

import java.time.OffsetDateTime;

import tracker.collector.serviceday.DayType;

/**
 * A stored arrival as the API returns it, with the timetable its service day ran.
 *
 * @param dayType null if the day isn't in the service day table (shouldn't happen)
 * @param summer  whether the day was in the summer timetable period; null like dayType
 */
public record RecordedArrival(
        short lineId,
        short stopCode,
        Short delaySeconds,
        Short vehicleNo,
        OffsetDateTime arrivedAt,
        DayType dayType,
        Boolean summer) {
}
