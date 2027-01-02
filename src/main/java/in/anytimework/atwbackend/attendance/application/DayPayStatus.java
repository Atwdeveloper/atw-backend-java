package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;

import java.util.List;

/**
 * What one attendance row pays right now (payroll redesign step 1h-3, plan §18 AJ-10, AL-3, AO-1): the ONE finality
 * rule the trial clock ({@link AttendanceService#isFinalWorkedDay}), the day-final event, the payroll walk and the
 * crediting routine all share, so they can never disagree about a day.
 *
 * <p>Exactly one of three outcomes:</p>
 * <ul>
 *   <li><b>waiting</b> ({@link #waiting()} set): the day isn't final yet and nothing on it is credited now;</li>
 *   <li><b>creditable</b>: a worked day whose own credit can be made now. Its extra pay may still wait:
 *       {@link #overtimePending()} and {@link #weekOffWorkPending()} hold back only that extra credit (the
 *       {@link ApprovalSubject#extraPayOnly()} subjects, AJ-16, AL-3), and {@link #weekOffWorkRejected()} means the
 *       week-off extra is never paid (the hours are, AJ-14);</li>
 *   <li><b>settled</b> (neither): final, and it pays nothing, or a Salary paid day off ({@link #paidDayOff()}) when the
 *       row is an unworked week-off ({@code WEEK_OFF}, plan §18 AP-3).</li>
 * </ul>
 *
 * @param waiting             why the day isn't final yet; {@code null} once it is
 * @param creditable          a worked day whose own credit (DAY, or SALARY_DAY on a Salary assignment) can be made now
 * @param paidDayOff          a {@code WEEK_OFF} row of a Salary assignment, nothing pending: credited as a paid day off
 *                            with the row's attendance id, exactly like a week-off with no row (AI-3)
 * @param overtimePending     a creditable day whose current {@code OVERTIME} decision is still pending
 * @param weekOffWorkPending  a creditable day whose current {@code WEEK_OFF_WORK} decision is still pending
 * @param weekOffWorkRejected a creditable day whose current {@code WEEK_OFF_WORK} decision was rejected
 */
public record DayPayStatus(WaitingReason waiting, boolean creditable, boolean paidDayOff, boolean overtimePending,
                    boolean weekOffWorkPending, boolean weekOffWorkRejected) {

    public DayPayStatus {
        if (waiting != null && (creditable || paidDayOff)) {
            throw new IllegalArgumentException("A day waiting for " + waiting + " has nothing to credit yet");
        }
        if (creditable && paidDayOff) {
            throw new IllegalArgumentException("A day is either worked or a paid day off, never both");
        }
        if (!creditable && (overtimePending || weekOffWorkPending || weekOffWorkRejected)) {
            throw new IllegalArgumentException("Only a creditable worked day has extra pay to wait for or to refuse");
        }
    }

    /**
     * Classifies one row, checked in this order:
     * <ol>
     *   <li>a pending current decision about the day itself ({@link ApprovalSubject#holdsDay()}) waits
     *       {@code APPROVAL_PENDING};</li>
     *   <li>a {@code WEEK_OFF} row waits {@code APPROVAL_PENDING} while any current decision other than a correction
     *       request is pending; otherwise it is settled, a paid day off for Salary and nothing for every other type
     *       (plan §18 AP-3);</li>
     *   <li>any other row that isn't {@code PRESENT} (an absence, a paid leave day) waits {@code APPROVAL_PENDING} while
     *       anything but a correction request is pending; otherwise it is settled and pays nothing (the EL fund pays
     *       leave in Phase 2);</li>
     *   <li>no check-out waits {@code CHECKOUT_MISSING};</li>
     *   <li>Piece Rate units not yet decided (approved or rejected, AN-4) wait {@code UNITS_PENDING};</li>
     *   <li>otherwise the day is creditable, with the state of its extra-pay decisions.</li>
     * </ol>
     * A pending {@code OVERTIME} or {@code WEEK_OFF_WORK} decision never holds the day: it holds only its own extra pay.
     * A pending {@code CORRECTION} is treated as nothing at all (payroll redesign step 2a-2, plan §18 AS-57): the day
     * it corrects is credited the same with or without it, so it never stops the walk, the settled mark or a Salary paid
     * day off ({@link AttendanceApprovals#anyPending} leaves it out; it never holds the day).
     *
     * @param row       the attendance row, read under its lock wherever a credit follows
     * @param current   the row's current decisions (one per subject at most), read under the same lock
     * @param pieceRate whether the assignment's vacancy is Piece Rate
     * @param salary    whether the assignment is paid by Salary (only an unworked week-off's pay depends on it)
     */
    public static DayPayStatus of(Attendance row, List<AttendanceApproval> current, boolean pieceRate, boolean salary) {
        if (AttendanceApprovals.dayHeld(current)) {
            return waitingFor(WaitingReason.APPROVAL_PENDING);
        }
        if (row.getStatus() == AttendanceStatus.WEEK_OFF) {
            return AttendanceApprovals.anyPending(current) ? waitingFor(WaitingReason.APPROVAL_PENDING) : settled(salary);
        }
        if (row.getStatus() != AttendanceStatus.PRESENT) {
            return AttendanceApprovals.anyPending(current) ? waitingFor(WaitingReason.APPROVAL_PENDING) : settled(false);
        }
        if (row.getCheckOutAt() == null) {
            return waitingFor(WaitingReason.CHECKOUT_MISSING);
        }
        if (pieceRate && !AttendanceApprovals.unitsDecided(current)) {
            return waitingFor(WaitingReason.UNITS_PENDING); // not recorded yet, or waiting for the checker
        }
        return new DayPayStatus(null, true, false, decisionPending(current, ApprovalSubject.OVERTIME),
                decisionPending(current, ApprovalSubject.WEEK_OFF_WORK),
                decisionRejected(current, ApprovalSubject.WEEK_OFF_WORK));
    }

    /** Whether an extra-pay decision of the day is still pending (its credit waits, the day's doesn't). */
    boolean extraPending() {
        return overtimePending || weekOffWorkPending;
    }

    /** Whether the day has a credit to make now: its worked-day credit, or a Salary paid day off. */
    public boolean hasCredit() {
        return creditable || paidDayOff;
    }

    private static DayPayStatus waitingFor(WaitingReason reason) {
        return new DayPayStatus(reason, false, false, false, false, false);
    }

    private static DayPayStatus settled(boolean paidDayOff) {
        return new DayPayStatus(null, false, paidDayOff, false, false, false);
    }

    /** Whether the day's current decision of {@code subject} is still pending. */
    private static boolean decisionPending(List<AttendanceApproval> current, ApprovalSubject subject) {
        return AttendanceApprovals.currentOf(current, subject).filter(AttendanceApproval::isPending).isPresent();
    }

    /** Whether the day's current decision of {@code subject} was rejected. */
    private static boolean decisionRejected(List<AttendanceApproval> current, ApprovalSubject subject) {
        return AttendanceApprovals.currentOf(current, subject)
                .filter(a -> a.getStatus() == ApprovalStatus.REJECTED).isPresent();
    }
}
