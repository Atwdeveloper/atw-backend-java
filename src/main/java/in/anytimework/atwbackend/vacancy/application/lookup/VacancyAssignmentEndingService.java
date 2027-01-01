package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The attendance module's cross-module entry point for ending a worker's currently-active assignment for
 * a SYSTEM/attendance-driven reason ({@link AssignmentEndedReason#AUTO_EXIT_ABSENCE}/
 * {@link AssignmentEndedReason#DAY1_NO_SHOW}) - the narrow write-side counterpart to
 * {@link VacancyAssignmentLookupService}'s reads. Mirrors {@code VacancyApplicationService#removeWorker}'s
 * company-initiated removal path (same pessimistic vacancy-row lock, same {@code headcountFilled}
 * decrement, same {@code autoRefillEnabled} "just decrement, never search for a replacement" scope), but
 * is a genuinely different, narrower operation: no {@code removalReason}/{@code exitRating}/
 * {@code companyCaused} concept applies to a system-triggered ending at all (per the governing spec, there
 * is no rating impact here) - see {@code VacancyApplication#recordAttendanceDrivenEnd}'s own Javadoc.
 *
 * <p>Implemented as a new, separate class in this package rather than added to
 * {@code VacancyApplicationService} directly, for the same concurrent-edit-avoidance reason
 * {@code VacancyApplicationRepository}'s own Javadoc documents.</p>
 *
 * <p>Payroll redesign step 1f added the payroll credit sweep's one write here too: {@link #markPayrollSettled},
 * which takes a finished assignment off the sweep's work list
 * ({@link VacancyAssignmentLookupService#findAssignmentIdsToSweep}).</p>
 */
public interface VacancyAssignmentEndingService {

    /**
     * Ends the worker's currently-active assignment on this vacancy for {@code reason}, and publishes
     * {@link VacancyAssignmentEndedEvent} as its last step (plan §18 AO-Q3), delivered once the caller's transaction
     * commits. Every ending other than a company removal must come through here, so the event is never skipped.
     *
     * @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException if {@code vacancyId} doesn't exist
     * @throws in.anytimework.atwbackend.shared.exception.BusinessRuleException if the worker has no currently-active assignment on this vacancy
     */
    void endAssignment(UUID vacancyId, UUID workerId, AssignmentEndedReason reason);

    /**
     * Records that payroll has finished with a FINISHED assignment ({@code payroll_settled_at = now}), so the payroll
     * sweep stops visiting it. The sweep calls this once every employed day of the assignment is credited and no held
     * unpaid-trial credit is left. "Finished" means the assignment has ended, or its vacancy's end date is before
     * today (payroll finishes a vacancy's assignments the night after its end date; the nightly expiry then ends them,
     * plan §18 BC-5). Runs in its
     * own transaction. Calling it again for an already-settled assignment changes nothing.
     *
     * <p>The sweep passes the vacancy end date it walked to. If an admin changed the end date in the meantime (the
     * vacancy row is locked here, so the check sees the committed value), nothing is settled and {@code false} comes
     * back: the next sweep walks to the new end date first, so added days are never skipped.</p>
     *
     * @param walkedThroughVacancyEndDate the vacancy end date the sweep used for this assignment
     * @return {@code true} when the assignment is settled (now or before), {@code false} when its vacancy end date
     *         changed since the sweep read it
     * @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException if the application doesn't exist
     * @throws IllegalStateException if it is not an ACCEPTED assignment, or it is not finished yet (it has not ended
     *                               and its vacancy's end date is today or later): a caller bug, never a user error
     */
    boolean markPayrollSettled(UUID vacancyApplicationId, LocalDate walkedThroughVacancyEndDate);
}
