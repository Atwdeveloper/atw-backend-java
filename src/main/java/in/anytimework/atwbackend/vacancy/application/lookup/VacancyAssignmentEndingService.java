package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;

import java.util.UUID;

/**
 * The attendance module's cross-module entry point for ending a worker's currently-active assignment for
 * a SYSTEM/attendance-driven reason ({@link AssignmentEndedReason#AUTO_EXIT_ABSENCE}/
 * {@link AssignmentEndedReason#DAY1_NO_SHOW}) - the narrow write-side counterpart to
 * {@link VacancyScheduleLookup}'s reads. Mirrors {@code VacancyApplicationService#removeWorker}'s
 * company-initiated removal path (same pessimistic vacancy-row lock, same {@code headcountFilled}
 * decrement, same {@code autoRefillEnabled} "just decrement, never search for a replacement" scope), but
 * is a genuinely different, narrower operation: no {@code removalReason}/{@code exitRating}/
 * {@code companyCaused} concept applies to a system-triggered ending at all (per the governing spec, there
 * is no rating impact here) - see {@code VacancyApplication#recordAttendanceDrivenEnd}'s own Javadoc.
 *
 * <p>Implemented as a new, separate class in this package rather than added to
 * {@code VacancyApplicationService} directly, for the same concurrent-edit-avoidance reason
 * {@code VacancyAttendanceAssignmentRepository}'s own Javadoc documents.</p>
 */
public interface VacancyAssignmentEndingService {

    /**
     * @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException if {@code vacancyId} doesn't exist
     * @throws in.anytimework.atwbackend.shared.exception.BusinessRuleException if the worker has no currently-active assignment on this vacancy
     */
    void endAssignment(UUID vacancyId, UUID workerId, AssignmentEndedReason reason);
}
