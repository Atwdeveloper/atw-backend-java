package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.application.SalaryMonthDays.DayClass;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.CorrectionFacts;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryMonthFacts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link SalaryMonthDays}: which days of a Salary assignment's month count for the Fixed-mode month-end adjustment
 * (payroll redesign step 2b, rule R4). Each employed date is classified by the first rule that matches: a PRESENT row
 * is worked; a date whose leave drew Earned Leave, or an ON_LEAVE_PAID row, is paid leave (L); a row still waiting for
 * a decision waits; an absence row is an unpaid absence (U); any other row is neither; a date with no row is a paid day
 * off on a week-off, else an unpaid absence on an ended assignment and waiting on an active one.
 *
 * <p>Pure unit tests: no Spring context, no database; the rows and decisions are real entities. January 2027 runs from
 * Friday the 1st to Sunday the 31st, and its Sundays (3, 10, 17, 24 and 31) are the vacancy's week-off. A punched day
 * runs from 09:00 to 18:00 IST.</p>
 */
class SalaryMonthDaysTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate JAN_1 = jan(1);
    private static final LocalDate JAN_31 = jan(31);
    /** A working day. */
    private static final LocalDate MONDAY = jan(11);
    /** A week-off. */
    private static final LocalDate SUNDAY = jan(10);
    private static final Predicate<LocalDate> SUNDAYS = date -> date.getDayOfWeek() == DayOfWeek.SUNDAY;
    /** The classifier's last argument: whether the assignment has ended. */
    private static final boolean ACTIVE = false;
    private static final boolean ENDED = true;
    private static final Instant REQUESTED_AT = Instant.parse("2027-01-11T12:30:00Z");
    private static final Instant DECIDED_AT = Instant.parse("2027-01-12T04:30:00Z");

    private final UUID assignmentId = UUID.randomUUID();
    private final UUID maker = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();

    // ---- fixtures ---------------------------------------------------------------------------------------------

    private static LocalDate jan(int day) {
        return LocalDate.of(2027, 1, day);
    }

    private static LocalDate apr(int day) {
        return LocalDate.of(2027, 4, day);
    }

    private static Instant ist(LocalDate date, int hour) {
        return date.atTime(hour, 0).atZone(IST).toInstant();
    }

    private static Attendance withId(Attendance row) {
        ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
        return row;
    }

    /** A day checked in online at 09:00 IST and not checked out (yet). */
    private Attendance checkedIn(LocalDate date) {
        return withId(new Attendance(assignmentId, date, ist(date, 9), null, null, false, null, true, 0.9));
    }

    /** A day punched online from 09:00 to 18:00 IST. */
    private Attendance worked(LocalDate date) {
        Attendance row = checkedIn(date);
        row.recordCheckOut(ist(date, 18), null, null, false, null, true, 0.9, null);
        return row;
    }

    /** A row with no punch: an absence, a paid leave day or an unworked week-off. */
    private Attendance row(LocalDate date, AttendanceStatus status) {
        return withId(new Attendance(assignmentId, date, status));
    }

    /** A worked row on every working day of the window (every day but Sunday), by date. */
    private Map<LocalDate, Attendance> workedEveryWorkingDay(LocalDate firstDay, LocalDate lastDay) {
        Map<LocalDate, Attendance> rows = new HashMap<>();
        for (LocalDate date = firstDay; !date.isAfter(lastDay); date = date.plusDays(1)) {
            if (!SUNDAYS.test(date)) {
                rows.put(date, worked(date));
            }
        }
        return rows;
    }

    /** A decision still open on the row (here an overtime decision): the walk's "waiting" ({@link DayPayStatus}). */
    private AttendanceApproval pendingDecision(Attendance row) {
        return AttendanceApproval.overtime(row.getId(), 120, maker, REQUESTED_AT);
    }

    /** One date by R4: its row (or none), the row's current decisions and the dates whose leave drew EL. */
    private static DayClass classOf(LocalDate date, Attendance row, List<AttendanceApproval> decisions,
                                    Set<LocalDate> elLeaveDates, boolean ended) {
        Map<UUID, List<AttendanceApproval>> byDay = row == null ? Map.of() : Map.of(row.getId(), decisions);
        return SalaryMonthDays.classifyDay(date, row, byDay, elLeaveDates, SUNDAYS, ended);
    }

    /** A row's date by R4 on an active assignment, with no decision and no Earned Leave drawn. */
    private static DayClass classOf(Attendance row) {
        return classOf(row.getAttendanceDate(), row, List.of(), Set.of(), ACTIVE);
    }

    // ---- one date, rule by rule (R4) ----------------------------------------------------------------------------

    /** Rule 1: worked, on a working day or a week-off. */
    @Test
    void aPresentRow_isWorked() {
        assertThat(classOf(worked(MONDAY))).isEqualTo(DayClass.WORKED);
        assertThat(classOf(worked(SUNDAY))).isEqualTo(DayClass.WORKED);
    }

    /**
     * Rule 1 comes first (critique finding 5): Earned Leave was drawn when the leave was approved in advance, and the
     * worker came in anyway. The day is paid as a worked day, so it is neither cut nor paid leave.
     */
    @Test
    void aPresentRow_whoseLeaveDrewEarnedLeaveInAdvance_isWorked_notPaidLeave() {
        assertThat(classOf(MONDAY, worked(MONDAY), List.of(), Set.of(MONDAY), ACTIVE)).isEqualTo(DayClass.WORKED);
    }

    /**
     * Rule 1 comes before the waiting rule: a PRESENT row counts as worked even before it is final (no check-out yet,
     * or its manual entry still waiting for the checker). If it later turns into an absence (a rejected manual entry),
     * the walk passes the month end again, because its settled mark stays before that day.
     */
    @Test
    void aPresentRowNotFinalYet_isWorked_notWaiting() {
        Attendance noCheckOut = checkedIn(MONDAY);
        Attendance entered = withId(new Attendance(assignmentId, MONDAY, ist(MONDAY, 9), ist(MONDAY, 18), null, maker,
                false));
        AttendanceApproval manualEntry = AttendanceApproval.manualEntry(entered.getId(), maker, ist(MONDAY, 9),
                ist(MONDAY, 18), REQUESTED_AT);

        assertThat(classOf(noCheckOut)).isEqualTo(DayClass.WORKED);
        assertThat(classOf(MONDAY, entered, List.of(manualEntry), Set.of(), ACTIVE)).isEqualTo(DayClass.WORKED);
    }

    /**
     * Rule 2: the EL fund pays the day, so it is never cut, whether its row is an excused absence, the row still waits
     * for a decision, or there is no row yet.
     */
    @Test
    void aDateWhoseLeaveDrewEarnedLeave_isPaidLeave() {
        Set<LocalDate> el = Set.of(MONDAY);
        Attendance onLeave = row(MONDAY, AttendanceStatus.ABSENT_EXCUSED);
        Attendance waiting = row(MONDAY, AttendanceStatus.ABSENT_EXCUSED);

        assertThat(classOf(MONDAY, onLeave, List.of(), el, ACTIVE)).isEqualTo(DayClass.PAID_LEAVE);
        assertThat(classOf(MONDAY, waiting, List.of(pendingDecision(waiting)), el, ACTIVE))
                .isEqualTo(DayClass.PAID_LEAVE);
        assertThat(classOf(MONDAY, null, List.of(), el, ACTIVE)).isEqualTo(DayClass.PAID_LEAVE);
        assertThat(classOf(MONDAY, null, List.of(), el, ENDED)).isEqualTo(DayClass.PAID_LEAVE);
    }

    /** Rule 3, before the waiting rule. */
    @Test
    void anOnLeavePaidRow_isPaidLeave() {
        Attendance leave = row(MONDAY, AttendanceStatus.ON_LEAVE_PAID);

        assertThat(classOf(leave)).isEqualTo(DayClass.PAID_LEAVE);
        assertThat(classOf(MONDAY, leave, List.of(pendingDecision(leave)), Set.of(), ACTIVE))
                .isEqualTo(DayClass.PAID_LEAVE);
    }

    /**
     * Rule 4, before the absence rule: however it came about, a decision still open on the row makes the day wait, as
     * it does in the walk. Once it is decided, the absence counts.
     */
    @Test
    void anAbsenceWithADecisionStillOpen_isWaiting_untilItIsDecided() {
        Attendance absent = row(MONDAY, AttendanceStatus.ABSENT_UNEXCUSED);
        AttendanceApproval decision = pendingDecision(absent);

        assertThat(classOf(MONDAY, absent, List.of(decision), Set.of(), ACTIVE)).isEqualTo(DayClass.WAITING);
        assertThat(classOf(MONDAY, absent, List.of(decision), Set.of(), ENDED)).isEqualTo(DayClass.WAITING);

        decision.approve(approver, DECIDED_AT, 90, null);

        assertThat(classOf(MONDAY, absent, List.of(decision), Set.of(), ACTIVE)).isEqualTo(DayClass.UNPAID);
    }

    /** Rule 4, before rule 6: an unworked week-off row with a decision still open waits too. */
    @Test
    void anUnworkedWeekOffRowWithADecisionStillOpen_isWaiting() {
        Attendance weekOff = row(SUNDAY, AttendanceStatus.WEEK_OFF);

        assertThat(classOf(SUNDAY, weekOff, List.of(pendingDecision(weekOff)), Set.of(), ACTIVE))
                .isEqualTo(DayClass.WAITING);
    }

    /** Rule 5: the spec makes both kinds of absence "Absent, unpaid" (MS §7.6). */
    @ParameterizedTest
    @EnumSource(value = AttendanceStatus.class, names = {"ABSENT_UNEXCUSED", "ABSENT_EXCUSED"})
    void anAbsenceRow_isAnUnpaidAbsence(AttendanceStatus absence) {
        assertThat(classOf(row(MONDAY, absence))).isEqualTo(DayClass.UNPAID);
        assertThat(classOf(MONDAY, row(MONDAY, absence), List.of(), Set.of(), ENDED)).isEqualTo(DayClass.UNPAID);
    }

    /**
     * Critique finding 6: a pending leave (or one approved without Earned Leave) leaves the day an excused absence with
     * no EL drawn, so it is an unpaid absence, never waiting. An EL draw later makes it paid leave (and payroll posts
     * the positive difference).
     */
    @Test
    void aPendingLeave_isAnUnpaidAbsence_untilItDrawsEarnedLeave() {
        Attendance onLeave = row(MONDAY, AttendanceStatus.ABSENT_EXCUSED);

        assertThat(classOf(MONDAY, onLeave, List.of(), Set.of(), ACTIVE)).isEqualTo(DayClass.UNPAID);
        assertThat(classOf(MONDAY, onLeave, List.of(), Set.of(MONDAY), ACTIVE)).isEqualTo(DayClass.PAID_LEAVE);
    }

    /**
     * Rule 6: an unworked week-off row is paid as a day off, never an absence or leave. A correction request still
     * pending on it (the row a request creates for a credited week-off that had none, plan §18 AS-53) holds nothing
     * (AS-57), so it doesn't make the day wait.
     */
    @Test
    void anUnworkedWeekOffRow_isNeitherCutNorPaidLeave_evenWithACorrectionRequestPending() {
        Attendance weekOff = row(SUNDAY, AttendanceStatus.WEEK_OFF);
        AttendanceApproval correction = AttendanceApproval.correction(weekOff.getId(), maker,
                new CorrectionFacts(null, ist(SUNDAY, 9), ist(SUNDAY, 18), null, null, false),
                CorrectionFacts.prior(AttendanceStatus.WEEK_OFF, null, null, null, null),
                "The worker came in on the week-off.", "ab".repeat(32), new BigDecimal("645.16"),
                new BigDecimal("645.16"), REQUESTED_AT);

        assertThat(classOf(weekOff)).isEqualTo(DayClass.OTHER);
        assertThat(classOf(SUNDAY, weekOff, List.of(correction), Set.of(), ACTIVE)).isEqualTo(DayClass.OTHER);
    }

    /** Rule 7: a week-off with no row is a Salary paid day off, on an active or an ended assignment alike. */
    @Test
    void aWeekOffWithNoRow_isAPaidDayOff_neverAnAbsence() {
        assertThat(classOf(SUNDAY, null, List.of(), Set.of(), ACTIVE)).isEqualTo(DayClass.PAID_DAY_OFF);
        assertThat(classOf(SUNDAY, null, List.of(), Set.of(), ENDED)).isEqualTo(DayClass.PAID_DAY_OFF);
    }

    /**
     * Rule 7: a working day with no row is an unpaid absence on an ended assignment (plan §18 AI-19: the close-out
     * never visits it and the walk pays it nothing), and waiting on an active one (its attendance is missing).
     */
    @Test
    void aWorkingDayWithNoRow_isUnpaidOnAnEndedAssignment_andWaitingOnAnActiveOne() {
        assertThat(classOf(MONDAY, null, List.of(), Set.of(), ENDED)).isEqualTo(DayClass.UNPAID);
        assertThat(classOf(MONDAY, null, List.of(), Set.of(), ACTIVE)).isEqualTo(DayClass.WAITING);
    }

    /** Only the row's own current decisions count, looked up by its id; a row with no id yet has none. */
    @Test
    void anotherRowsDecision_holdsNothingHere() {
        Attendance absent = row(MONDAY, AttendanceStatus.ABSENT_UNEXCUSED);
        Attendance otherDay = row(jan(12), AttendanceStatus.ABSENT_UNEXCUSED);
        Map<UUID, List<AttendanceApproval>> decisions = Map.of(otherDay.getId(), List.of(pendingDecision(otherDay)));
        Attendance unsaved = new Attendance(assignmentId, MONDAY, AttendanceStatus.ABSENT_UNEXCUSED);

        assertThat(SalaryMonthDays.classifyDay(MONDAY, absent, decisions, Set.of(), SUNDAYS, ACTIVE))
                .isEqualTo(DayClass.UNPAID);
        assertThat(SalaryMonthDays.classifyDay(MONDAY, unsaved, decisions, Set.of(), SUNDAYS, ACTIVE))
                .isEqualTo(DayClass.UNPAID);
    }

    // ---- the month: the facts payroll is handed -----------------------------------------------------------------

    /**
     * Plan Example 4's month: every working day of January worked except 12 January (an unannounced absence) and 19
     * January (a leave approved without Earned Leave); the Sundays have no row. Payroll gets E = 31, U = 2 and L = 0,
     * the facts behind the adjustment of −248.138958.
     */
    @Test
    void example4sMonth_givesTwoUnpaidAbsencesInThirtyOneEmployedDays() {
        Map<LocalDate, Attendance> rows = workedEveryWorkingDay(JAN_1, JAN_31);
        rows.put(jan(12), row(jan(12), AttendanceStatus.ABSENT_UNEXCUSED));
        rows.put(jan(19), row(jan(19), AttendanceStatus.ABSENT_EXCUSED));

        SalaryMonthFacts facts = SalaryMonthDays.classify(JAN_1, JAN_31, rows, Map.of(), Set.of(), SUNDAYS, ACTIVE);

        assertThat(facts.firstDay()).isEqualTo(JAN_1);
        assertThat(facts.lastDay()).isEqualTo(JAN_31);
        assertThat(facts.workMonth()).isEqualTo(YearMonth.of(2027, 1));
        assertThat(facts.employedDays()).isEqualTo(31);
        assertThat(facts.unpaidAbsenceDates()).containsExactly(jan(12), jan(19));
        assertThat(facts.paidLeaveDates()).isEmpty();
        assertThat(facts.waitingDates()).isEmpty();
    }

    /**
     * Every rule in one month, each date in at most one list and every list in date order. The only working day with
     * no row (Thursday 28 January) waits on an active assignment and is an unpaid absence once the assignment ended.
     */
    @Test
    void aMonthWithEveryKindOfDay_listsEachDateOnce_inDateOrder() {
        Map<LocalDate, Attendance> rows = workedEveryWorkingDay(JAN_1, JAN_31);
        rows.put(jan(4), row(jan(4), AttendanceStatus.ABSENT_UNEXCUSED)); // rule 5: unpaid
        rows.put(jan(5), row(jan(5), AttendanceStatus.ABSENT_EXCUSED)); // rule 2: its leave drew EL, paid leave
        rows.put(jan(6), row(jan(6), AttendanceStatus.ON_LEAVE_PAID)); // rule 3: paid leave
        // The 7th stays worked although its leave drew EL in advance (rule 1).
        rows.put(jan(8), row(jan(8), AttendanceStatus.ABSENT_EXCUSED)); // rule 5: a pending leave, unpaid
        Attendance stillOpen = row(jan(9), AttendanceStatus.ABSENT_UNEXCUSED);
        rows.put(jan(9), stillOpen); // rule 4: a decision still open, waiting
        rows.put(jan(11), checkedIn(jan(11))); // rule 1: no check-out yet, worked
        rows.put(jan(17), row(jan(17), AttendanceStatus.WEEK_OFF)); // rule 6: an unworked week-off row, neither
        rows.remove(jan(28)); // rule 7: no row on a working day
        // The other Sundays (3, 10, 24 and 31) have no row: paid days off (rule 7).
        Map<UUID, List<AttendanceApproval>> decisions = Map.of(stillOpen.getId(), List.of(pendingDecision(stillOpen)));
        Set<LocalDate> el = Set.of(jan(5), jan(7));

        SalaryMonthFacts active = SalaryMonthDays.classify(JAN_1, JAN_31, rows, decisions, el, SUNDAYS, ACTIVE);
        SalaryMonthFacts ended = SalaryMonthDays.classify(JAN_1, JAN_31, rows, decisions, el, SUNDAYS, ENDED);

        assertThat(active.employedDays()).isEqualTo(31);
        assertThat(active.unpaidAbsenceDates()).containsExactly(jan(4), jan(8));
        assertThat(active.paidLeaveDates()).containsExactly(jan(5), jan(6));
        assertThat(active.waitingDates()).containsExactly(jan(9), jan(28));
        assertThat(ended.employedDays()).isEqualTo(31);
        assertThat(ended.unpaidAbsenceDates()).containsExactly(jan(4), jan(8), jan(28));
        assertThat(ended.paidLeaveDates()).containsExactly(jan(5), jan(6));
        assertThat(ended.waitingDates()).containsExactly(jan(9));
    }

    /**
     * The leaver of the calculator's example: April 2027, last employed day Saturday 10 April, absent on Friday the
     * 9th. The window is 1 to 10 April (E = 10, U = 1). The rows and EL dates outside it (30 and 31 March, 12 and 13
     * April) don't count, and nor do the working days after the leaving day, which have no row.
     */
    @Test
    void aLeaversWindow_ignoresRowsAndEarnedLeaveDatesOutsideIt() {
        Map<LocalDate, Attendance> rows = workedEveryWorkingDay(apr(1), apr(10));
        rows.put(apr(9), row(apr(9), AttendanceStatus.ABSENT_UNEXCUSED));
        rows.put(LocalDate.of(2027, 3, 31), row(LocalDate.of(2027, 3, 31), AttendanceStatus.ABSENT_UNEXCUSED));
        rows.put(apr(12), row(apr(12), AttendanceStatus.ABSENT_UNEXCUSED));
        Set<LocalDate> el = Set.of(LocalDate.of(2027, 3, 30), apr(13));

        SalaryMonthFacts facts = SalaryMonthDays.classify(apr(1), apr(10), rows, Map.of(), el, SUNDAYS, ENDED);

        assertThat(facts.firstDay()).isEqualTo(apr(1));
        assertThat(facts.lastDay()).isEqualTo(apr(10));
        assertThat(facts.employedDays()).isEqualTo(10);
        assertThat(facts.unpaidAbsenceDates()).containsExactly(apr(9));
        assertThat(facts.paidLeaveDates()).isEmpty();
        assertThat(facts.waitingDates()).isEmpty();
    }

    @Test
    void theWindow_isOneOrMoreDaysOfOneMonth() {
        assertThatThrownBy(() -> SalaryMonthDays.classify(JAN_31, JAN_1, Map.of(), Map.of(), Set.of(), SUNDAYS, ACTIVE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A Salary month's window is one or more days of one month, not 2027-01-31 to 2027-01-01");
        assertThatThrownBy(() -> SalaryMonthDays.classify(JAN_31, LocalDate.of(2027, 2, 1), Map.of(), Map.of(),
                Set.of(), SUNDAYS, ACTIVE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A Salary month's window is one or more days of one month, not 2027-01-31 to 2027-02-01");

        // One day is a window: an assignment that started on the month's last day, a Sunday with no row.
        SalaryMonthFacts lastDayOnly = SalaryMonthDays.classify(JAN_31, JAN_31, Map.of(), Map.of(), Set.of(), SUNDAYS,
                ACTIVE);

        assertThat(lastDayOnly.employedDays()).isEqualTo(1);
        assertThat(lastDayOnly.unpaidAbsenceDates()).isEmpty();
        assertThat(lastDayOnly.paidLeaveDates()).isEmpty();
        assertThat(lastDayOnly.waitingDates()).isEmpty();
    }

    @Test
    void aMissingInput_isRefused_namingIt() {
        Map<LocalDate, Attendance> rows = Map.of();
        Map<UUID, List<AttendanceApproval>> decisions = Map.of();
        Set<LocalDate> el = Set.of();

        assertThatThrownBy(() -> SalaryMonthDays.classify(null, JAN_31, rows, decisions, el, SUNDAYS, ACTIVE))
                .isInstanceOf(NullPointerException.class).hasMessage("firstDay");
        assertThatThrownBy(() -> SalaryMonthDays.classify(JAN_1, null, rows, decisions, el, SUNDAYS, ACTIVE))
                .isInstanceOf(NullPointerException.class).hasMessage("lastDay");
        assertThatThrownBy(() -> SalaryMonthDays.classify(JAN_1, JAN_31, null, decisions, el, SUNDAYS, ACTIVE))
                .isInstanceOf(NullPointerException.class).hasMessage("rows");
        assertThatThrownBy(() -> SalaryMonthDays.classify(JAN_1, JAN_31, rows, null, el, SUNDAYS, ACTIVE))
                .isInstanceOf(NullPointerException.class).hasMessage("decisions");
        assertThatThrownBy(() -> SalaryMonthDays.classify(JAN_1, JAN_31, rows, decisions, null, SUNDAYS, ACTIVE))
                .isInstanceOf(NullPointerException.class).hasMessage("elLeaveDates");
        assertThatThrownBy(() -> SalaryMonthDays.classify(JAN_1, JAN_31, rows, decisions, el, null, ACTIVE))
                .isInstanceOf(NullPointerException.class).hasMessage("weekOff");
    }
}
