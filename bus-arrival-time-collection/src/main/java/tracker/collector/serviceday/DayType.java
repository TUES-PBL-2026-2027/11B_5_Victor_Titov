package tracker.collector.serviceday;

import java.util.Locale;

/** Which timetable a service day runs. Public holidays run the weekend timetable. */
public enum DayType {
    WEEKDAY(0),
    WEEKEND(1);

    private final short code;

    DayType(int code) {
        this.code = (short) code;
    }

    /** As stored in service_day.day_type. */
    public short code() {
        return code;
    }

    public static DayType fromCode(short code) {
        for (DayType t : values()) if (t.code == code) return t;
        throw new IllegalArgumentException("Unknown day type code " + code);
    }

    /** "weekday" or "WEEKEND" (any case); null or blank means no filter. */
    public static DayType parse(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("dayType must be WEEKDAY or WEEKEND, not '" + value + "'");
        }
    }
}
