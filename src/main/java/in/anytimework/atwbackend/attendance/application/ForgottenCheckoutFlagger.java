package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The forgotten check-out flags (plan §18 AJ-13, AL-10, AO-Q3): one open day flagged at its limit, and every open day
 * of an assignment that can no longer take its check-out. Split out of {@link AttendanceService} as a pure move (plan
 * {@code docs/payroll-redesign-plan.md} §18 BC-10): the service builds one in its constructor and delegates to it, and
 * keeps the transaction on its own {@link AttendanceService#flagForgottenCheckouts}.
 *
 * <p>Not a bean. A day's limits ({@link AttendanceService#forgottenCheckoutLimit},
 * {@link AttendanceService#checkOutClosesAt}) are read from the raw service instance that built it, never through the
 * Spring proxy, so they stay plain calls, exactly as they were inside the service.</p>
 */
final class ForgottenCheckoutFlagger {

    private final AttendanceService attendanceService;
    private final AttendanceRepository attendances;
    private final AttendanceApprovals approvals;
    private final VacancyAssignmentLookupService scheduleLookup;
    private final Clock clock;

    ForgottenCheckoutFlagger(AttendanceService attendanceService, AttendanceRepository attendances,
                             AttendanceApprovals approvals, VacancyAssignmentLookupService scheduleLookup,
                             Clock clock) {
        this.attendanceService = attendanceService;
        this.attendances = attendances;
        this.approvals = approvals;
        this.scheduleLookup = scheduleLookup;
        this.clock = clock;
    }

    /**
     * Flags an open day as a forgotten check-out (plan §18 AJ-13, AL-10): the check-out is pre-filled with the day's
     * limit ({@link AttendanceService#forgottenCheckoutLimit}: the shift end, or the moment the assignment ended when
     * that came earlier, plan §18 AO-Q3; never earlier than the check-in), no overtime is recorded (a forgotten
     * check-out stays capped at that limit), and a {@code FORGOTTEN_CHECKOUT} decision is opened - always for a person
     * to approve, never self-approved (MS §7.5). Shared by check-in, check-out, the admin's "flag as forgotten" action,
     * the ending's listener and the hourly job (both through {@link #flagForgottenCheckouts}); the caller holds the
     * day's row lock and has checked the day is open.
     *
     * @param flaggedByAdminId the admin who flagged it by hand; null when the system did (a late punch, an ending, the
     *                         job)
     */
    void flagForgottenCheckout(Attendance row, VacancyAssignmentSummary assignment, UUID flaggedByAdminId,
                               Instant now) {
        Instant limit = attendanceService.forgottenCheckoutLimit(row.getAttendanceDate(), assignment).at();
        Instant prefill = row.getCheckInAt() != null && row.getCheckInAt().isAfter(limit) ? row.getCheckInAt() : limit;
        row.markForgottenCheckout(prefill);
        attendances.save(row);
        approvals.open(AttendanceApproval.request(row.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, flaggedByAdminId,
                now));
    }

    /**
     * Flags an assignment's open days (checked in, never checked out) that can no longer take their check-out as
     * forgotten check-outs at their limit, and returns how many it flagged:
     * <ul>
     *   <li><b>An ended assignment:</b> every open day, at once (plan §18 AO-Q3): it takes no more check-outs, so its
     *       open day would otherwise stay open for good. Reads no setting.</li>
     *   <li><b>A running assignment:</b> each open day whose check-out has closed
     *       ({@link AttendanceService#checkOutClosesAt}: the cut-off, or the next date's check-in opening when that is
     *       sooner; plan §18 AJ-13, AO-Q1). A day still taking its check-out stays open.</li>
     * </ul>
     * Run by {@link VacancyAssignmentEndedListener} after an ending commits, and by the hourly job for every assignment
     * with an open day ({@code AttendanceJobs#flagClosedCheckOuts}, payroll redesign step 1h-4): that is also the
     * backstop for a manual entry racing an ending.
     *
     * <p>Locks the open days first ({@link AttendanceRepository#findOpenCheckInsForUpdate}, the lock order every writer
     * of a day uses: the attendance row, then its decision rows), and reads the assignment only after the lock, so a
     * concurrent check-out, check-in or manual entry of the same days queues up behind it or in front of it. Nothing
     * open - the usual case: the worker wasn't checked in, already checked out, or the day is already flagged - returns
     * 0 at once without reading the assignment. Safe to repeat: a flagged day is no longer open, so a redelivered event
     * flags nothing twice. Never locks a vacancy row.</p>
     *
     * @return the number of days flagged: 0 when nothing is open, or nothing open has closed on a running assignment
     * @throws in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException when a running
     *         assignment's day needs a setting with no value then (the forgotten check-out cut-off, the earliest
     *         check-in): nothing is flagged
     */
    int flagForgottenCheckouts(UUID vacancyApplicationId) {
        List<Attendance> open = attendances.findOpenCheckInsForUpdate(vacancyApplicationId);
        if (open.isEmpty()) {
            return 0;
        }
        VacancyAssignmentSummary assignment = scheduleLookup.get(vacancyApplicationId);
        Instant now = clock.instant();
        if (assignment.assignmentEndedAt() != null) {
            flagEveryOpenDay(open, assignment, now);
            return open.size();
        }
        int flagged = 0;
        for (Attendance row : open) {
            if (!now.isBefore(attendanceService.checkOutClosesAt(row.getAttendanceDate(), assignment))) {
                flagForgottenCheckout(row, assignment, null, now);
                flagged++;
            }
        }
        return flagged;
    }

    /** An ended assignment takes no more check-outs: each of its open days is flagged at its limit (plan §18 AO-Q3). */
    void flagEveryOpenDay(List<Attendance> open, VacancyAssignmentSummary assignment, Instant now) {
        for (Attendance row : open) {
            flagForgottenCheckout(row, assignment, null, now);
        }
    }
}
