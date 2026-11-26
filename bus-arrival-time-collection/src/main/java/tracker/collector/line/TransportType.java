package tracker.collector.line;

/** Stored in the database as {@link #code()}. Never renumber existing values. */
public enum TransportType {
    BUS(0),
    TRAM(1),
    TROLLEYBUS(2),
    METRO(3);

    private final short code;

    TransportType(int code) {
        this.code = (short) code;
    }

    public short code() {
        return code;
    }

    public static TransportType fromCode(short code) {
        for (TransportType t : values()) {
            if (t.code == code) return t;
        }
        throw new IllegalArgumentException("Unknown transport type code: " + code);
    }
}
