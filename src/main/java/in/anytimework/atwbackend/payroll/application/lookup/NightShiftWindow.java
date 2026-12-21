package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;

/**
 * The night shift window from Payroll Settings (plan §4.4 "Night shift window", starting value 22:00-06:00). It may
 * cross midnight. The ONE overlap rule, so vacancy's transport-safety check and payroll's Night Allowance can never
 * disagree about which shift is a night shift.
 *
 * @param start the window's start, e.g. 22:00
 * @param end   the window's end, e.g. 06:00 (never equal to {@code start})
 */
public record NightShiftWindow(LocalTime start, LocalTime end) {

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final int MINUTES_A_DAY = 24 * 60;

    public NightShiftWindow {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (start.equals(end)) {
            throw new IllegalArgumentException("A night shift window can't start and end at the same time");
        }
    }

    /**
     * True when the shift {@code [shiftStart, shiftEnd)} touches this window AT ALL (any part of the shift is at
     * night), not "is the whole shift at night". Both the shift and the window may cross midnight, so each becomes one
     * or two minute ranges on one day before a plain overlap test. A zero-length shift ({@code shiftStart ==
     * shiftEnd}) counts as the full 24 hours: for a safety check, "needs a transport-safety check" is the safe answer.
     */
    public boolean overlaps(LocalTime shiftStart, LocalTime shiftEnd) {
        for (int[] shift : minuteRanges(shiftStart, shiftEnd)) {
            for (int[] night : minuteRanges(start, end)) {
                if (shift[0] < night[1] && night[0] < shift[1]) {
                    return true;
                }
            }
        }
        return false;
    }

    /** {@code 22:00-06:00}, for messages. */
    public String text() {
        return HH_MM.format(start) + "-" + HH_MM.format(end);
    }

    private static List<int[]> minuteRanges(LocalTime from, LocalTime to) {
        int fromMinute = from.toSecondOfDay() / 60;
        int toMinute = to.toSecondOfDay() / 60;
        if (fromMinute < toMinute) {
            return List.of(new int[]{fromMinute, toMinute});
        }
        return List.of(new int[]{fromMinute, MINUTES_A_DAY}, new int[]{0, toMinute});
    }
}
