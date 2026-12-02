package tracker.collector.gtfs.schedule;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Optional;

/**
 * Scheduled arrival times of every trip, looked up by the trip id the live feeds use.
 * Stored as compact arrays per trip (~700k stop times fit in a few MB).
 */
public final class TripTimetable {

    private record TripTimes(String serviceId, String[] stopIds, int[] arrivalSeconds) {
    }

    private final Map<String, TripTimes> trips;
    private final ServiceCalendar calendar;
    private final ZoneId zone;

    private TripTimetable(Map<String, TripTimes> trips, ServiceCalendar calendar, ZoneId zone) {
        this.trips = trips;
        this.calendar = calendar;
        this.zone = zone;
    }

    public int tripCount() {
        return trips.size();
    }

    public boolean hasTrip(String tripId) {
        return trips.containsKey(tripId);
    }

    /**
     * When the timetable says this trip reaches this stop, on the service date closest to {@code near}.
     * A trip with the same id runs on many dates, and after-midnight times (e.g. 25:10:00) belong to
     * the previous day's service, so yesterday, today and tomorrow are all considered.
     */
    public Optional<Instant> scheduledArrival(String tripId, String stopId, Instant near) {
        TripTimes trip = trips.get(tripId);
        if (trip == null) return Optional.empty();
        LocalDate around = near.atZone(zone).toLocalDate();
        Instant best = null;
        for (int i = 0; i < trip.stopIds().length; i++) {
            if (!trip.stopIds()[i].equals(stopId)) continue;
            for (LocalDate date = around.minusDays(1); !date.isAfter(around.plusDays(1)); date = date.plusDays(1)) {
                if (!calendar.isActive(trip.serviceId(), date)) continue;
                Instant candidate = serviceDayStart(date).plusSeconds(trip.arrivalSeconds()[i]);
                if (best == null || distance(candidate, near) < distance(best, near)) best = candidate;
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * For each date from {@code from} to {@code to}, whether it runs the weekend timetable.
     * Sofia's services have no names, so it is worked out from the calendar: a service that, while it
     * is valid, runs on Saturdays and Sundays but hardly any weekdays is a weekend service (and the
     * other way round), and a date runs the timetable most of its trips come from. Public holidays,
     * which run weekend services, so count as weekend days. Services that run every day don't count;
     * a date with only those falls back to Saturday/Sunday.
     */
    public Map<LocalDate, Boolean> weekendTimetableDays(LocalDate from, LocalDate to) {
        List<LocalDate> dates = from.datesUntil(to.plusDays(1)).toList();
        Map<String, Integer> tripsByService = new HashMap<>();
        trips.values().forEach(t -> tripsByService.merge(t.serviceId(), 1, Integer::sum));

        // leaning: +trips for weekend services, -trips for weekday services
        Map<String, Integer> leaning = new HashMap<>();
        tripsByService.forEach((service, tripCount) -> {
            int first = -1, last = -1;
            boolean[] active = new boolean[dates.size()];
            for (int i = 0; i < dates.size(); i++) {
                active[i] = calendar.isActive(service, dates.get(i));
                if (active[i]) {
                    if (first < 0) first = i;
                    last = i;
                }
            }
            if (first < 0) return;
            int weekendDays = 0, weekendActive = 0, weekdays = 0, weekdaysActive = 0;
            for (int i = first; i <= last; i++) {
                if (isSaturdayOrSunday(dates.get(i))) {
                    weekendDays++;
                    if (active[i]) weekendActive++;
                } else {
                    weekdays++;
                    if (active[i]) weekdaysActive++;
                }
            }
            double weekendShare = weekendDays == 0 ? 0 : (double) weekendActive / weekendDays;
            double weekdayShare = weekdays == 0 ? 0 : (double) weekdaysActive / weekdays;
            double lean = weekendShare - weekdayShare;
            if (lean > 0.5) leaning.put(service, tripCount);
            else if (lean < -0.5) leaning.put(service, -tripCount);
        });

        Map<LocalDate, Boolean> weekend = new TreeMap<>();
        for (LocalDate date : dates) {
            long balance = 0;
            for (var e : leaning.entrySet()) {
                if (calendar.isActive(e.getKey(), date)) balance += e.getValue();
            }
            weekend.put(date, balance == 0 ? isSaturdayOrSunday(date) : balance > 0);
        }
        return weekend;
    }

    private static boolean isSaturdayOrSunday(LocalDate date) {
        return date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    /** GTFS times count from "noon minus 12 hours", which stays correct on daylight-saving days. */
    private Instant serviceDayStart(LocalDate date) {
        return date.atTime(12, 0).atZone(zone).minusHours(12).toInstant();
    }

    private static long distance(Instant a, Instant b) {
        return Math.abs(Duration.between(a, b).toSeconds());
    }

    /** Collects trips.txt and stop_times.txt rows in any order, then builds the compact timetable. */
    static final class Builder {

        private final Map<String, String> serviceByTrip = new HashMap<>();
        private final Map<String, StopTimes> stopTimesByTrip = new HashMap<>();
        private final Map<String, String> interned = new HashMap<>();

        void addTrip(String tripId, String serviceId) {
            serviceByTrip.put(tripId, intern(serviceId));
        }

        void addStopTime(String tripId, String stopId, int sequence, int arrivalSeconds) {
            stopTimesByTrip.computeIfAbsent(tripId, k -> new StopTimes()).add(sequence, intern(stopId), arrivalSeconds);
        }

        TripTimetable build(ServiceCalendar calendar, ZoneId zone) {
            Map<String, TripTimes> trips = HashMap.newHashMap(stopTimesByTrip.size());
            stopTimesByTrip.forEach((tripId, times) -> {
                String serviceId = serviceByTrip.get(tripId);
                if (serviceId != null) trips.put(tripId, times.toTripTimes(serviceId));
            });
            return new TripTimetable(Map.copyOf(trips), calendar, zone);
        }

        private String intern(String s) {
            return interned.computeIfAbsent(s, k -> k);
        }
    }

    private static final class StopTimes {
        private int size;
        private int[] sequence = new int[16];
        private String[] stopIds = new String[16];
        private int[] seconds = new int[16];

        void add(int seq, String stopId, int arrivalSeconds) {
            if (size == sequence.length) {
                sequence = Arrays.copyOf(sequence, size * 2);
                stopIds = Arrays.copyOf(stopIds, size * 2);
                seconds = Arrays.copyOf(seconds, size * 2);
            }
            sequence[size] = seq;
            stopIds[size] = stopId;
            seconds[size] = arrivalSeconds;
            size++;
        }

        /** Sorts by stop_sequence, since stop_times.txt rows are not guaranteed to be in order. */
        TripTimes toTripTimes(String serviceId) {
            Integer[] order = new Integer[size];
            for (int i = 0; i < size; i++) order[i] = i;
            Arrays.sort(order, (a, b) -> Integer.compare(sequence[a], sequence[b]));
            String[] sortedStops = new String[size];
            int[] sortedSeconds = new int[size];
            for (int i = 0; i < size; i++) {
                sortedStops[i] = stopIds[order[i]];
                sortedSeconds[i] = seconds[order[i]];
            }
            return new TripTimes(serviceId, sortedStops, sortedSeconds);
        }
    }
}
