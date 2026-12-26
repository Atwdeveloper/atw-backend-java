package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryMonthFacts;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Which days of a Salary assignment's month count for the Fixed-mode month-end adjustment (payroll redesign step 2b,
 * rule R4): the facts payroll's {@code postMonthEndAdjustment} reads, worked out from attendance alone. Payroll owns
 * the money and never reads attendance (the module rule), so attendance hands it the month's days already sorted:
 * the unpaid absences it cuts at salary ÷ N instead of salary ÷ days in month (U), the paid leave days it leaves out of
 * the salary days (L), and the days not decided yet (shown on the adjustment, cut later if they turn into absences).
 * Pure: no Spring, no database, so each rule can be tested alone.
 *
 * <p><b>The window</b> is the assignment's employed days in the month ({@link SalaryMonthPoster} works it out): from
 * the later of the month's 1st and day 1 to the earlier of the month's end and the last employed day. Its length is
 * E. Each date is classified by the first rule that matches ({@link #classifyDay}):</p>
 * <ol>
 *   <li>a {@code PRESENT} row is worked: never cut and never paid leave, even when Earned Leave was drawn for it in
 *       advance (a day worked after an approval made in advance keeps the EL drawn, but it is paid as a worked day);
 *       a worked day still waiting (no check-out, a pending manual entry) counts as worked too: if it later turns into
 *       an absence (a rejected manual entry, plan §18 AN-2), the walk passes the month end again, because the settled
 *       mark stays before it;</li>
 *   <li>a date whose leave application drew Earned Leave ({@code elApplied}) is paid leave (L): it is paid from the EL
 *       fund, not as salary (plan D15; that payout is a later step), so it is never cut at salary ÷ N;</li>
 *   <li>an {@code ON_LEAVE_PAID} row is paid leave (L);</li>
 *   <li>a row still waiting for a decision ({@link DayPayStatus#waiting()}, the walk's own rule) is waiting;</li>
 *   <li>an {@code ABSENT_UNEXCUSED} or {@code ABSENT_EXCUSED} row is an unpaid absence (U): the spec makes both kinds
 *       "Absent, unpaid" (MS §7.6). A pending leave, or one approved without EL, counts here; a later EL draw fires a
 *       {@link SalaryMonthChangedEvent}, and payroll posts the positive difference;</li>
 *   <li>any other row (an unworked {@code WEEK_OFF} row) is neither cut nor paid leave;</li>
 *   <li>no row: a week-off of the vacancy is a paid day off; any other day is an unpaid absence on an ended assignment
 *       (plan §18 AI-19: the close-out never visits it, and the walk pays it nothing) and waiting on an active one
 *       (its attendance is missing).</li>
 * </ol>
 */
final class SalaryMonthDays {

    private SalaryMonthDays() {
    }

    /**
     * What one employed day of the month is for the month-end adjustment (R4). Payroll is handed only the
     * {@link #UNPAID}, {@link #PAID_LEAVE} and {@link #WAITING} dates; the others count only in E.
     */
    enum DayClass {
        /** A {@code PRESENT} row (rule 1). */
        WORKED,
        /** Earned Leave drawn for the date, or an {@code ON_LEAVE_PAID} row (rules 2 and 3): L. */
        PAID_LEAVE,
        /** A row waiting for a decision (rule 4), or an active assignment's working day with no row (rule 7). */
        WAITING,
        /** An absence row (rule 5), or an ended assignment's working day with no row (rule 7): U. */
        UNPAID,
        /** Any other row, such as an unworked {@code WEEK_OFF} row (rule 6). */
        OTHER,
        /** A week-off of the vacancy with no row (rule 7): a Salary paid day off. */
        PAID_DAY_OFF
    }

    /**
     * Classifies every date of the window (see the class Javadoc) into the month's facts. Rows and EL dates outside
     * the window are ignored, so a caller may pass more than the window.
     *
     * @param firstDay     the window's first day
     * @param lastDay      the window's last day, in the same month
     * @param rows         the assignment's attendance rows by date
     * @param decisions    the rows' current decisions by attendance id; a row with none may be missing
     * @param elLeaveDates the dates whose leave application drew Earned Leave
     * @param weekOff      whether a date falls on one of the vacancy's week-off days
     * @param ended        whether the assignment has ended (a working day with no row is then an unpaid absence)
     * @return the window with its unpaid absences, paid leave days and waiting days, each in date order
     * @throws IllegalArgumentException when the window is empty or spans two months
     */
    static SalaryMonthFacts classify(LocalDate firstDay, LocalDate lastDay, Map<LocalDate, Attendance> rows,
                                     Map<UUID, List<AttendanceApproval>> decisions, Set<LocalDate> elLeaveDates,
                                     Predicate<LocalDate> weekOff, boolean ended) {
        Objects.requireNonNull(firstDay, "firstDay");
        Objects.requireNonNull(lastDay, "lastDay");
        Objects.requireNonNull(rows, "rows");
        Objects.requireNonNull(decisions, "decisions");
        Objects.requireNonNull(elLeaveDates, "elLeaveDates");
        Objects.requireNonNull(weekOff, "weekOff");
        if (firstDay.isAfter(lastDay) || !YearMonth.from(firstDay).equals(YearMonth.from(lastDay))) {
            throw new IllegalArgumentException("A Salary month's window is one or more days of one month, not "
                    + firstDay + " to " + lastDay);
        }
        List<LocalDate> unpaidAbsences = new ArrayList<>();
        List<LocalDate> paidLeave = new ArrayList<>();
        List<LocalDate> waiting = new ArrayList<>();
        for (LocalDate date = firstDay; !date.isAfter(lastDay); date = date.plusDays(1)) {
            switch (classifyDay(date, rows.get(date), decisions, elLeaveDates, weekOff, ended)) {
                case UNPAID -> unpaidAbsences.add(date);
                case PAID_LEAVE -> paidLeave.add(date);
                case WAITING -> waiting.add(date);
                case WORKED, OTHER, PAID_DAY_OFF -> {
                    // Neither cut nor paid leave: it counts only in E, the window's length.
                }
            }
        }
        return new SalaryMonthFacts(firstDay, lastDay, unpaidAbsences, paidLeave, waiting);
    }

    /**
     * One date of the window, by the first of R4's rules that matches (see the class Javadoc).
     *
     * @param row the date's attendance row; {@code null} when it has none
     */
    static DayClass classifyDay(LocalDate date, Attendance row, Map<UUID, List<AttendanceApproval>> decisions,
                                Set<LocalDate> elLeaveDates, Predicate<LocalDate> weekOff, boolean ended) {
        if (row != null && row.getStatus() == AttendanceStatus.PRESENT) {
            return DayClass.WORKED; // 1. worked, even with EL drawn in advance
        }
        if (elLeaveDates.contains(date)) {
            return DayClass.PAID_LEAVE; // 2. the EL fund pays it
        }
        if (row == null) { // 7. no row
            if (weekOff.test(date)) {
                return DayClass.PAID_DAY_OFF;
            }
            return ended ? DayClass.UNPAID : DayClass.WAITING;
        }
        if (row.getStatus() == AttendanceStatus.ON_LEAVE_PAID) {
            return DayClass.PAID_LEAVE; // 3.
        }
        if (DayPayStatus.of(row, currentDecisions(row, decisions), false, true).waiting() != null) {
            return DayClass.WAITING; // 4. a decision about the day is still pending
        }
        return switch (row.getStatus()) {
            case ABSENT_UNEXCUSED, ABSENT_EXCUSED -> DayClass.UNPAID; // 5.
            default -> DayClass.OTHER; // 6. an unworked WEEK_OFF row
        };
    }

    /** A row's current decisions; none for a row with no id yet (an unsaved row can't have any). */
    private static List<AttendanceApproval> currentDecisions(Attendance row,
                                                             Map<UUID, List<AttendanceApproval>> decisions) {
        List<AttendanceApproval> current = row.getId() == null ? null : decisions.get(row.getId());
        return current != null ? current : List.of();
    }
}
