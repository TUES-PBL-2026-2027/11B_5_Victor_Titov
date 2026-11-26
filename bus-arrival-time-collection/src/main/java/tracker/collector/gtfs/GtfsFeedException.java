package tracker.collector.gtfs;

/** A feed could not be downloaded or its content could not be read. */
public class GtfsFeedException extends RuntimeException {

    public GtfsFeedException(String message) {
        super(message);
    }

    public GtfsFeedException(String message, Throwable cause) {
        super(message, cause);
    }
}
