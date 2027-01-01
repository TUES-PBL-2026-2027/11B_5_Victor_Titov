package tracker.collector.gtfs.schedule;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which dates each service (a set of trips) runs on, from calendar.txt (weekly patterns)
 * and calendar_dates.txt (single dates added or removed). Sofia only uses calendar_dates.txt.
 */
public final class ServiceCalendar {

    private static final long FIRST_DAY = LocalDate.of(2000, 1, 1).toEpochDay();

    private record WeeklyRule(Set<DayOfWeek> days, LocalDate start, LocalDate end) {
    }

    private final Map<String, List<WeeklyRule>> rules = new HashMap<>();
    private final Map<String, BitSet> added = new HashMap<>();
    private final Map<String, BitSet> removed = new HashMap<>();

    ServiceCalendar() {
    }

    public boolean isActive(String serviceId, LocalDate date) {
        int day = index(date);
        if (day < 0) return false;
        if (isSet(removed, serviceId, day)) return false;
        if (isSet(added, serviceId, day)) return true;
        for (WeeklyRule rule : rules.getOrDefault(serviceId, List.of())) {
            if (rule.days().contains(date.getDayOfWeek()) && !date.isBefore(rule.start()) && !date.isAfter(rule.end())) {
                return true;
            }
        }
        return false;
    }

    void addWeeklyRule(String serviceId, Set<DayOfWeek> days, LocalDate start, LocalDate end) {
        if (days.isEmpty()) return;
        rules.computeIfAbsent(serviceId, k -> new ArrayList<>()).add(new WeeklyRule(EnumSet.copyOf(days), start, end));
    }

    /** @param exceptionType 1 = service added on this date, 2 = service removed */
    void addException(String serviceId, LocalDate date, int exceptionType) {
        int day = index(date);
        if (day < 0) return;
        var target = exceptionType == 1 ? added : exceptionType == 2 ? removed : null;
        if (target != null) target.computeIfAbsent(serviceId, k -> new BitSet()).set(day);
    }

    private static boolean isSet(Map<String, BitSet> days, String serviceId, int day) {
        BitSet bits = days.get(serviceId);
        return bits != null && bits.get(day);
    }

    private static int index(LocalDate date) {
        long day = date.toEpochDay() - FIRST_DAY;
        return day < 0 || day > Integer.MAX_VALUE ? -1 : (int) day;
    }
}
