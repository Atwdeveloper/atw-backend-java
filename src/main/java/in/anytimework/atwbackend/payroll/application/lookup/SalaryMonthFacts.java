package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The attendance facts of one Salary assignment's work month that its month-end adjustment needs (payroll redesign
 * step 2b), as attendance classified them. Payroll never reads attendance itself: attendance hands these over through
 * a {@link SalaryMonthFactsSource}.
 *
 * <p>The <b>window</b> is the assignment's employed days of the month, {@code firstDay} to {@code lastDay} (both
 * included): the month itself, cut at the assignment's first day and at its last one when it ended in the month. A
 * date of the window is in at most one of the three lists; a date in none is a worked day, a paid day off (a week-off)
 * or any other day that neither costs nor pays leave. The lists are kept sorted and free of repeats, so their sizes are
 * the counts the formula uses.</p>
 *
 * @param firstDay           the window's first day
 * @param lastDay            the window's last day (the adjustment credit's date)
 * @param unpaidAbsenceDates the window's unpaid absences (U): each costs salary ÷ M
 * @param paidLeaveDates     the window's days paid as Earned Leave (L): left out of the days the month pays from the
 *                           salary
 * @param waitingDates       the window's days still waiting for attendance or a decision: neither, for now (a later
 *                           change posts the difference once they are decided)
 */
public record SalaryMonthFacts(LocalDate firstDay, LocalDate lastDay, List<LocalDate> unpaidAbsenceDates,
                               List<LocalDate> paidLeaveDates, List<LocalDate> waitingDates) {

    /**
     * @throws NullPointerException     when a day, a list or a date in a list is missing
     * @throws IllegalArgumentException when the window is empty or spans two months, when a date is outside the window,
     *                                  or when a date is listed twice (in one list, or in two of them)
     */
    public SalaryMonthFacts {
        Objects.requireNonNull(firstDay, "firstDay");
        Objects.requireNonNull(lastDay, "lastDay");
        if (lastDay.isBefore(firstDay)) {
            throw new IllegalArgumentException("The month's window ends (" + lastDay + ") before it starts ("
                    + firstDay + ")");
        }
        if (!YearMonth.from(firstDay).equals(YearMonth.from(lastDay))) {
            throw new IllegalArgumentException("The month's window must stay in one month: " + firstDay + " to "
                    + lastDay);
        }
        unpaidAbsenceDates = sortedInWindow(unpaidAbsenceDates, "unpaidAbsenceDates", firstDay, lastDay);
        paidLeaveDates = sortedInWindow(paidLeaveDates, "paidLeaveDates", firstDay, lastDay);
        waitingDates = sortedInWindow(waitingDates, "waitingDates", firstDay, lastDay);
        Set<LocalDate> seen = new HashSet<>();
        for (List<LocalDate> dates : List.of(unpaidAbsenceDates, paidLeaveDates, waitingDates)) {
            for (LocalDate date : dates) {
                if (!seen.add(date)) {
                    throw new IllegalArgumentException(date + " is in more than one of the unpaid, paid leave and"
                            + " waiting lists");
                }
            }
        }
    }

    /** The work month (the window's month). */
    public YearMonth workMonth() {
        return YearMonth.from(firstDay);
    }

    /** How many days the window has (E), both ends included. */
    public int employedDays() {
        return Math.toIntExact(ChronoUnit.DAYS.between(firstDay, lastDay) + 1);
    }

    /** A sorted, unmodifiable copy of one list, after checking each date is in the window and listed once. */
    private static List<LocalDate> sortedInWindow(List<LocalDate> dates, String name, LocalDate firstDay,
                                                  LocalDate lastDay) {
        List<LocalDate> sorted = new ArrayList<>(List.copyOf(Objects.requireNonNull(dates, name)));
        sorted.sort(null);
        LocalDate previous = null;
        for (LocalDate date : sorted) {
            if (date.isBefore(firstDay) || date.isAfter(lastDay)) {
                throw new IllegalArgumentException(name + " has " + date + ", outside the month's window " + firstDay
                        + " to " + lastDay);
            }
            if (date.equals(previous)) {
                throw new IllegalArgumentException(name + " has " + date + " twice");
            }
            previous = date;
        }
        return List.copyOf(sorted);
    }
}
