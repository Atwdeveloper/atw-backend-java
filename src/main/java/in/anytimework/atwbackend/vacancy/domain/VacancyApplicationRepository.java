package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code VacancyApplicationService} is this module's first real caller (see {@link VacancyApplication}'s
 * class Javadoc). No pessimistic locking of its own is needed on the finder below - every mutating
 * caller already locks the PARENT {@code vacancy} row first (via
 * {@code VacancyRepository#findByIdForUpdate}) before ever reading or writing a
 * {@code VacancyApplication} row in the same transaction, which already serializes two concurrent
 * callers against the same vacancy - see {@code VacancyApplicationService}'s own class Javadoc.
 */
public interface VacancyApplicationRepository extends JpaRepository<VacancyApplication, UUID> {

    /**
     * The currently-active assignment (if any) for this exact (vacancy, worker) pair - {@code status}
     * matches and {@code assignmentEndedAt} is still null. Backs both the direct-assign duplicate-guard
     * (a worker already actively assigned cannot be assigned again) and {@code removeWorker}'s own
     * lookup of the row to end.
     */
    Optional<VacancyApplication> findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
            UUID vacancyId, UUID workerId, VacancyApplicationStatus status);

    /**
     * Every CURRENTLY-ACTIVE assignment on one vacancy (every worker, not just one) - backs
     * {@code VacancyService.update}'s end-date-extension overlap check: for each worker still actively
     * assigned here, it must check whether THEIR OWN other currently-active assignment(s) elsewhere would
     * overlap the newly-extended period (see that method's own Javadoc).
     */
    List<VacancyApplication> findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(UUID vacancyId, VacancyApplicationStatus status);

    /**
     * Every application/assignment ever recorded against one vacancy - admin visibility, not scoped to
     * only currently-active rows (sort/paging come entirely from the caller's {@link Pageable}).
     */
    Page<VacancyApplication> findByVacancyId(UUID vacancyId, Pageable pageable);

    /**
     * Every application/assignment id ever recorded against one vacancy - bounded by that vacancy's own
     * realistic headcount history, deliberately never paginated (unlike {@link #findByVacancyId}, built
     * for admin screen display). Backs {@code vacancy.application.lookup.VacancyAssignmentLookupService
     * #applicationIdsForVacancy} - the attendance module's "every assignment under this vacancy posting"
     * report filter, resolved here rather than via a cross-module repository reach (see that interface's
     * own Javadoc).
     */
    @Query("select a.id from VacancyApplication a where a.vacancyId = :vacancyId")
    List<UUID> findIdsByVacancyId(@Param("vacancyId") UUID vacancyId);

    /** Every application/assignment id a given worker has ever had, across every vacancy - same "id-only, unpaged, lookup-service-backed" reasoning as {@link #findIdsByVacancyId}. */
    @Query("select a.id from VacancyApplication a where a.workerId = :workerId")
    List<UUID> findIdsByWorkerId(@Param("workerId") UUID workerId);

    /**
     * Every application/assignment id under any vacancy belonging to one company - an explicit JPQL
     * {@code join ... on} between two unrelated entities (valid since JPA 2.1; {@link VacancyApplication}
     * deliberately holds no JPA relationship to {@link Vacancy} - see that entity's own class Javadoc),
     * not a cross-module reach: both entities are owned by this SAME module, so joining them here is
     * ordinary intra-module querying, unlike how another module must only ever go through
     * {@code vacancy.application.lookup}.
     */
    @Query("select a.id from VacancyApplication a join Vacancy v on v.id = a.vacancyId where v.companyId = :companyId")
    List<UUID> findIdsByVacancyCompanyId(@Param("companyId") UUID companyId);

    /**
     * Every currently-active assignment's id, across every vacancy - backs the attendance module's
     * on-demand "close out missed days" batch job and the payroll engine's own per-credit sweep (both need
     * to enumerate every assignment that might have unprocessed facts). Deliberately unbounded/unpaginated:
     * a background/system job, not an end-user-facing listing - revisit with pagination if the
     * active-assignment count ever grows large enough to matter. Merged in from the former, separate
     * {@code VacancyAttendanceAssignmentRepository} (a second repository interface over this same entity,
     * created to avoid a concurrent-edit collision on this file during an earlier phase - see this
     * interface's own class Javadoc on reusing the same repository bean once that concurrency window closed).
     */
    @Query("select a.id from VacancyApplication a where a.status = :status and a.assignmentEndedAt is null")
    List<UUID> findIdsByStatusAndAssignmentEndedAtIsNull(@Param("status") VacancyApplicationStatus status);
}
