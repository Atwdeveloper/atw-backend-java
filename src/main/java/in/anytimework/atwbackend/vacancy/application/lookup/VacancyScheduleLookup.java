package in.anytimework.atwbackend.vacancy.application.lookup;

import java.util.List;
import java.util.UUID;

/**
 * Minimal, read-only lookup for the attendance module's online check-in/check-out engine - see
 * {@link VacancyScheduleSummary}'s own Javadoc for why this is a separate interface from
 * {@link VacancyApplicationLookupService} rather than an extension of it.
 */
public interface VacancyScheduleLookup {

    /**
     * @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException if {@code vacancyApplicationId} doesn't exist
     */
    VacancyScheduleSummary get(UUID vacancyApplicationId);

    /**
     * Every currently-active assignment's id - backs the "close out missed days" batch job. See
     * {@code vacancy.domain.VacancyAttendanceAssignmentRepository#findIdsByStatusAndAssignmentEndedAtIsNull}'s
     * own Javadoc for why this is deliberately unbounded.
     */
    List<UUID> findActiveAssignmentIds();
}
