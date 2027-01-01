package tracker.backend.timetable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import tracker.backend.gtfs.GtfsZip;
import tracker.backend.gtfs.GtfsClient;

/**
 * Keeps the timetable in the database up to date. Downloads it at startup and every
 * {@code timetable.refresh-interval}, and imports it only if it changed.
 */
@Component
@ConditionalOnProperty(name = "timetable.enabled", havingValue = "true")
public class TimetableService {

    private static final Logger log = LoggerFactory.getLogger(TimetableService.class);
    /** Increase this when the import code changes what it stores, so an unchanged file is imported again. */
    private static final int IMPORT_VERSION = 1;

    /** Least time between checks when {@link #checkSoon()} asks for an early one. */
    private static final Duration MIN_TIME_BETWEEN_CHECKS = Duration.ofMinutes(15);

    /**
     * @param current     the timetable in the database, or null
     * @param lastChecked the last successful comparison with Sofia's timetable, or null
     * @param lastError   why the latest check failed, or null if it succeeded
     */
    public record Status(Instant startedAt, TimetableImport current, Instant lastChecked, String lastError) {
    }

    private final GtfsClient client;
    private final TimetableImporter importer;
    private final TimetableProperties properties;
    private final Clock clock;
    private volatile Status status;
    private volatile boolean checkSoon;

    public TimetableService(GtfsClient client, TimetableImporter importer, TimetableProperties properties, Clock clock) {
        this.client = client;
        this.importer = importer;
        this.properties = properties;
        this.clock = clock;
        this.status = new Status(clock.instant(), importer.current().orElse(null), null, null);
    }

    public Status status() {
        return status;
    }

    /** Asks for a check before the next planned one, because the live feeds seem to use a newer timetable. */
    public void checkSoon() {
        checkSoon = true;
    }

    /** Runs every 5 minutes, so a failed check is retried after 5 minutes. */
    @Scheduled(initialDelay = 0, fixedDelay = 5, timeUnit = TimeUnit.MINUTES)
    void refreshIfDue() {
        Status before = status;
        Duration interval = checkSoon ? MIN_TIME_BETWEEN_CHECKS : properties.refreshInterval();
        if (before.lastChecked() != null
                && Duration.between(before.lastChecked(), clock.instant()).compareTo(interval) < 0) {
            return;
        }
        try {
            TimetableImport current = refresh(before.current());
            checkSoon = false;
            status = new Status(before.startedAt(), current, clock.instant(), null);
        } catch (RuntimeException | IOException e) {
            log.warn("Could not update the timetable, will retry in 5 minutes", e);
            status = new Status(before.startedAt(), before.current(), before.lastChecked(), e.toString());
        }
    }

    private TimetableImport refresh(TimetableImport current) throws IOException {
        Path file = Files.createTempFile("timetable", ".zip");
        try {
            client.downloadTimetable(file);
            String fingerprint = fingerprint(file);
            if (current != null && current.fingerprint().equals(fingerprint)) {
                log.info("The timetable has not changed since {}", current.importedAt());
                return current;
            }
            try (var zip = new GtfsZip(file)) {
                return importer.replaceWith(zip, fingerprint);
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private String fingerprint(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update((IMPORT_VERSION + " " + new TreeSet<>(properties.electricBusRoutes())).getBytes(StandardCharsets.UTF_8));
            try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
                in.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every Java has SHA-256
        }
    }
}
