package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.CorrectionFacts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pure unit tests (no Spring context, no database) for {@link DayPayStatus}, the one finality rule the trial clock, the
 * day-final event, the payroll walk and the crediting routine share (payroll redesign step 1h-3, plan §18 AJ-10, AL-3,
 * AO-1, AP-3), and a pending correction request that holds nothing (step 2a-2, AS-57). The rows and decisions are
 * real entities.
 *
 * <p>Tuesday 1 December 2026 is a working day; Sunday 6 December 2026 is the week-off. Each punched day runs from 09:00
 * to 18:00 IST.</p>
 */
class DayPayStatusTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate TUESDAY = LocalDate.of(2026, 12, 1);
    private static final LocalDate SUNDAY = LocalDate.of(2026, 12, 6);
    private static final Instant REQUESTED_AT = Instant.parse("2026-12-06T12:30:00Z");
    private static final Instant DECIDED_AT = Instant.parse("2026-12-07T04:30:00Z");

    /** Settled, and it pays nothing. */
    private static final DayPayStatus PAYS_NOTHING = new DayPayStatus(null, false, false, false, false, false);
    /** Settled as a Salary paid day off. */
    private static final DayPayStatus PAID_DAY_OFF = new DayPayStatus(null, false, true, false, false, false);
    /** A worked day credited now, nothing about its extra pay waiting or refused. */
    private static final DayPayStatus CREDITABLE = new DayPayStatus(null, true, false, false, false, false);

    private final UUID assignmentId = UUID.randomUUID();
    private final UUID maker = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();

    // ---- fixtures ---------------------------------------------------------------------------------------------

    private static DayPayStatus waiting(WaitingReason reason) {
        return new DayPayStatus(reason, false, false, false, false, false);
    }

    private static Instant ist(LocalDate date, int hour) {
        return date.atTime(hour, 0).atZone(IST).toInstant();
    }

    private static Attendance withId(Attendance row) {
        ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
        return row;
    }

    /** A day checked in online at 09:00 IST and never checked out. */
    private Attendance open(LocalDate date) {
        return withId(new Attendance(assignmentId, date, ist(date, 9), null, null, false, null, true, 0.9));
    }

    /** A day punched online from 09:00 to 18:00 IST. */
    private Attendance checkedOut(LocalDate date) {
        Attendance row = open(date);
        row.recordCheckOut(ist(date, 18), null, null, false, null, true, 0.9, null);
        return row;
    }

    /** A row with no punch in {@code status} (an absence or a leave day). */
    private Attendance withoutPunch(AttendanceStatus status) {
        return withId(new Attendance(assignmentId, TUESDAY, status));
    }

    /** A manual entry rejected on the week-off (plan §18 AP-3): an unworked week-off row. */
    private Attendance unworkedWeekOff() {
        Attendance row = withId(new Attendance(assignmentId, SUNDAY, ist(SUNDAY, 9), ist(SUNDAY, 18), null, maker, false));
        row.rejectManualEntry(AttendanceStatus.WEEK_OFF);
        return row;
    }

    /** A pending decision of {@code subject} on {@code day}, opened by its own factory. */
    private AttendanceApproval pending(Attendance day, ApprovalSubject subject) {
        return switch (subject) {
            case MANUAL_ENTRY -> AttendanceApproval.manualEntry(day.getId(), maker, ist(day.getAttendanceDate(), 9),
                    ist(day.getAttendanceDate(), 18), REQUESTED_AT);
            case OVERTIME -> AttendanceApproval.overtime(day.getId(), 120, null, REQUESTED_AT);
            case UNITS -> AttendanceApproval.units(day.getId(), new BigDecimal("40"), maker, REQUESTED_AT);
            case CORRECTION -> AttendanceApproval.correction(day.getId(), maker,
                    new CorrectionFacts(null, ist(day.getAttendanceDate(), 9), ist(day.getAttendanceDate(), 19), null,
                            null, false),
                    CorrectionFacts.prior(day.getStatus(), day.getCheckInAt(), day.getCheckOutAt(),
                            day.getUnitsCompleted(), day.getOvertimeMinutes()),
                    "The worker was at work until 19:00.", "ab".repeat(32), BigDecimal.TEN, BigDecimal.TEN,
                    REQUESTED_AT);
            default -> AttendanceApproval.request(day.getId(), subject, null, REQUESTED_AT);
        };
    }

    /** Approved by another admin (overtime: 90 of its 120 minutes; units: 35 of its 40). */
    private AttendanceApproval approved(Attendance day, ApprovalSubject subject) {
        AttendanceApproval decision = pending(day, subject);
        decision.approve(approver, DECIDED_AT, subject == ApprovalSubject.OVERTIME ? Integer.valueOf(90) : null,
                subject == ApprovalSubject.UNITS ? new BigDecimal("35") : null);
        return decision;
    }

    private AttendanceApproval rejected(Attendance day, ApprovalSubject subject) {
        AttendanceApproval decision = pending(day, subject);
        decision.reject(approver, DECIDED_AT, "Not agreed with the company.");
        return decision;
    }

    // ---- a worked day -----------------------------------------------------------------------------------------

    @Test
    void aCheckedOutPresentDayWithNothingPending_isCreditable() {
        DayPayStatus status = DayPayStatus.of(checkedOut(TUESDAY), List.of(), false, false);

        assertThat(status).isEqualTo(CREDITABLE);
        assertThat(status.hasCredit()).isTrue();
        assertThat(status.extraPending()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"MANUAL_ENTRY", "FORGOTTEN_CHECKOUT", "LATE_ARRIVAL", "NORMAL_DAY"})
    void eachPendingDecisionAboutTheDay_waitsApprovalPending_andCreditsNothing(ApprovalSubject subject) {
        Attendance day = checkedOut(TUESDAY);

        DayPayStatus status = DayPayStatus.of(day, List.of(pending(day, subject)), false, true);

        assertThat(status).isEqualTo(waiting(WaitingReason.APPROVAL_PENDING));
        assertThat(status.hasCredit()).isFalse();
    }

    @Test
    void aPendingDecisionAboutTheDay_comesFirst_evenWithoutACheckOutOrUnits() {
        // A manual entry without a check-out, waiting for its approver, on a Piece Rate day with no units yet.
        Attendance entry = withId(new Attendance(assignmentId, TUESDAY, ist(TUESDAY, 9), null, null, maker, false));

        assertThat(DayPayStatus.of(entry, List.of(pending(entry, ApprovalSubject.MANUAL_ENTRY)), true, false))
                .isEqualTo(waiting(WaitingReason.APPROVAL_PENDING));
    }

    /** Once decided the day is creditable: an approved late arrival, and a rejected normal day (still paid, AN-3). */
    @Test
    void aDecidedDecisionAboutTheDay_letsTheDayBeCredited() {
        Attendance day = checkedOut(TUESDAY);

        assertThat(DayPayStatus.of(day, List.of(approved(day, ApprovalSubject.LATE_ARRIVAL)), false, false))
                .isEqualTo(CREDITABLE);
        assertThat(DayPayStatus.of(day, List.of(rejected(day, ApprovalSubject.NORMAL_DAY)), false, false))
                .isEqualTo(CREDITABLE);
    }

    /** Plan §18 AJ-10, AL-3: a pending overtime holds back only the overtime credit, never the day's own. */
    @Test
    void aPendingOvertime_leavesTheDayCreditable_andHoldsOnlyItsExtraPay() {
        Attendance day = checkedOut(TUESDAY);

        DayPayStatus status = DayPayStatus.of(day, List.of(pending(day, ApprovalSubject.OVERTIME)), false, false);

        assertThat(status).isEqualTo(new DayPayStatus(null, true, false, true, false, false));
        assertThat(status.extraPending()).isTrue();
        assertThat(status.hasCredit()).isTrue();
    }

    @Test
    void aPendingWeekOffWork_leavesTheWorkedWeekOffCreditable_andHoldsOnlyItsExtraPay() {
        Attendance sunday = checkedOut(SUNDAY);

        DayPayStatus status = DayPayStatus.of(sunday,
                List.of(pending(sunday, ApprovalSubject.WEEK_OFF_WORK), pending(sunday, ApprovalSubject.OVERTIME)),
                false, true);

        assertThat(status).isEqualTo(new DayPayStatus(null, true, false, true, true, false));
        assertThat(status.extraPending()).isTrue();
    }

    /** AJ-14: rejected week-off work isn't paid its extra, the hours are; nothing about the day waits any more. */
    @Test
    void aRejectedWeekOffWork_isCreditable_andFlaggedRejected_withNothingWaiting() {
        Attendance sunday = checkedOut(SUNDAY);

        DayPayStatus status = DayPayStatus.of(sunday, List.of(rejected(sunday, ApprovalSubject.WEEK_OFF_WORK)), false,
                false);

        assertThat(status).isEqualTo(new DayPayStatus(null, true, false, false, false, true));
        assertThat(status.extraPending()).isFalse();
    }

    @Test
    void decidedExtras_areNeitherPendingNorRefused_exceptARejectedWeekOffWork() {
        Attendance sunday = checkedOut(SUNDAY);

        assertThat(DayPayStatus.of(sunday, List.of(approved(sunday, ApprovalSubject.WEEK_OFF_WORK),
                approved(sunday, ApprovalSubject.OVERTIME)), false, true)).isEqualTo(CREDITABLE);
        // A rejected overtime pays no overtime, but there is nothing left to wait for and no week-off extra refused.
        assertThat(DayPayStatus.of(sunday, List.of(rejected(sunday, ApprovalSubject.OVERTIME)), false, true))
                .isEqualTo(CREDITABLE);
    }

    @Test
    void noCheckOut_waitsCheckoutMissing() {
        assertThat(DayPayStatus.of(open(TUESDAY), List.of(), false, true))
                .isEqualTo(waiting(WaitingReason.CHECKOUT_MISSING));
    }

    @Test
    void pieceRate_waitsForItsUnitsToBeDecided_thenIsCreditable() {
        Attendance day = checkedOut(TUESDAY);

        assertThat(DayPayStatus.of(day, List.of(), true, false))
                .as("no units recorded yet").isEqualTo(waiting(WaitingReason.UNITS_PENDING));
        assertThat(DayPayStatus.of(day, List.of(pending(day, ApprovalSubject.UNITS)), true, false))
                .as("units waiting for the checker").isEqualTo(waiting(WaitingReason.UNITS_PENDING));
        assertThat(DayPayStatus.of(day, List.of(approved(day, ApprovalSubject.UNITS)), true, false))
                .as("units approved, here fewer").isEqualTo(CREDITABLE);
        assertThat(DayPayStatus.of(day, List.of(rejected(day, ApprovalSubject.UNITS)), true, false))
                .as("units rejected: credited with 0 units (AN-4)").isEqualTo(CREDITABLE);
    }

    @Test
    void units_matterOnlyForPieceRate() {
        assertThat(DayPayStatus.of(checkedOut(TUESDAY), List.of(), false, false)).isEqualTo(CREDITABLE);
    }

    // ---- a day that wasn't worked -----------------------------------------------------------------------------

    /** An absence or a paid leave day: settled with no pay (the EL fund pays leave in Phase 2), even for Salary. */
    @ParameterizedTest
    @EnumSource(value = AttendanceStatus.class, names = {"ABSENT_EXCUSED", "ABSENT_UNEXCUSED", "ON_LEAVE_PAID"})
    void anAbsenceOrALeaveDay_paysNothing_neverWaitingForACheckOut(AttendanceStatus absence) {
        assertThat(DayPayStatus.of(withoutPunch(absence), List.of(), false, true)).isEqualTo(PAYS_NOTHING);
        assertThat(DayPayStatus.of(withoutPunch(absence), List.of(), true, false)).isEqualTo(PAYS_NOTHING);
    }

    @ParameterizedTest
    @EnumSource(value = AttendanceStatus.class, names = {"ABSENT_EXCUSED", "ABSENT_UNEXCUSED", "ON_LEAVE_PAID"})
    void anAbsenceOrALeaveDay_waitsWhileAnythingIsPending(AttendanceStatus absence) {
        // Not a decision about the day itself, so only this step's own "anything pending" check holds it.
        Attendance day = withoutPunch(absence);

        assertThat(DayPayStatus.of(day, List.of(pending(day, ApprovalSubject.OVERTIME)), false, true))
                .isEqualTo(waiting(WaitingReason.APPROVAL_PENDING));
    }

    /** Plan §18 AP-3: an unworked week-off row pays like a week-off with no row - a Salary paid day off. */
    @Test
    void anUnworkedWeekOffRow_onSalary_isAPaidDayOff() {
        DayPayStatus status = DayPayStatus.of(unworkedWeekOff(), List.of(), false, true);

        assertThat(status).isEqualTo(PAID_DAY_OFF);
        assertThat(status.hasCredit()).isTrue();
        assertThat(status.creditable()).isFalse();
    }

    @Test
    void anUnworkedWeekOffRow_onEveryOtherType_paysNothing() {
        assertThat(DayPayStatus.of(unworkedWeekOff(), List.of(), false, false)).isEqualTo(PAYS_NOTHING);
        assertThat(DayPayStatus.of(unworkedWeekOff(), List.of(), true, false)).isEqualTo(PAYS_NOTHING);
    }

    @Test
    void anUnworkedWeekOffRow_waitsWhileAnythingIsPending_evenOnSalary() {
        Attendance weekOff = unworkedWeekOff();

        assertThat(DayPayStatus.of(weekOff, List.of(pending(weekOff, ApprovalSubject.UNITS)), false, true))
                .isEqualTo(waiting(WaitingReason.APPROVAL_PENDING));
    }

    // ---- a correction request (payroll redesign step 2a-2, plan §18 AS-57) ---------------------------------------

    /** A pending correction is treated as nothing: the day it corrects is credited the same with or without it. */
    @Test
    void aPendingCorrection_holdsNothing_onAWorkedDay() {
        Attendance day = checkedOut(TUESDAY);

        assertThat(DayPayStatus.of(day, List.of(pending(day, ApprovalSubject.CORRECTION)), false, false))
                .isEqualTo(CREDITABLE);
    }

    @ParameterizedTest
    @EnumSource(value = AttendanceStatus.class, names = {"ABSENT_EXCUSED", "ABSENT_UNEXCUSED", "ON_LEAVE_PAID"})
    void aPendingCorrection_holdsNothing_onAnAbsenceOrALeaveDay(AttendanceStatus absence) {
        Attendance day = withoutPunch(absence);

        assertThat(DayPayStatus.of(day, List.of(pending(day, ApprovalSubject.CORRECTION)), false, true))
                .isEqualTo(PAYS_NOTHING);
    }

    @Test
    void aPendingCorrection_holdsNothing_onAnUnworkedWeekOff_soSalaryStillPaysTheDayOff() {
        Attendance weekOff = unworkedWeekOff();

        assertThat(DayPayStatus.of(weekOff, List.of(pending(weekOff, ApprovalSubject.CORRECTION)), false, true))
                .isEqualTo(PAID_DAY_OFF);
    }

    // ---- the one rule, and the record's own guard ----------------------------------------------------------------

    /**
     * The trial clock's "final worked day" is exactly {@link DayPayStatus#creditable()}, for every type (Salary is
     * passed here; an unworked week-off's paid day off is never a worked day).
     */
    @Test
    void isFinalWorkedDay_isExactlyCreditable() {
        Attendance tuesday = checkedOut(TUESDAY);
        Attendance sunday = checkedOut(SUNDAY);
        Attendance openDay = open(TUESDAY);
        Attendance absent = withoutPunch(AttendanceStatus.ABSENT_UNEXCUSED);
        Attendance weekOff = unworkedWeekOff();
        List<Case> cases = List.of(
                new Case(tuesday, List.of(), false, true),
                new Case(tuesday, List.of(pending(tuesday, ApprovalSubject.NORMAL_DAY)), false, false),
                new Case(tuesday, List.of(pending(tuesday, ApprovalSubject.OVERTIME)), false, true),
                new Case(tuesday, List.of(pending(tuesday, ApprovalSubject.UNITS)), true, false),
                new Case(tuesday, List.of(approved(tuesday, ApprovalSubject.UNITS)), true, true),
                new Case(sunday, List.of(rejected(sunday, ApprovalSubject.WEEK_OFF_WORK)), false, true),
                new Case(openDay, List.of(), false, false),
                new Case(absent, List.of(), false, false),
                new Case(weekOff, List.of(), false, false));

        for (Case c : cases) {
            String description = c.row().getAttendanceDate() + " " + c.row().getStatus() + " " + c.current().stream()
                    .map(a -> a.getSubject() + " " + a.getStatus()).toList();
            assertThat(DayPayStatus.of(c.row(), c.current(), c.pieceRate(), true).creditable()).as(description)
                    .isEqualTo(c.finalWorkedDay());
            assertThat(AttendanceService.isFinalWorkedDay(c.row(), c.current(), c.pieceRate())).as(description)
                    .isEqualTo(c.finalWorkedDay());
        }
    }

    private record Case(Attendance row, List<AttendanceApproval> current, boolean pieceRate, boolean finalWorkedDay) {
    }

    @Test
    void theRecordRefusesAContradiction() {
        assertThatThrownBy(() -> new DayPayStatus(WaitingReason.APPROVAL_PENDING, true, false, false, false, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DayPayStatus(WaitingReason.FIRST_DAY_PENDING, false, true, false, false, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DayPayStatus(null, true, true, false, false, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DayPayStatus(null, false, false, true, false, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DayPayStatus(null, false, true, false, false, true))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
