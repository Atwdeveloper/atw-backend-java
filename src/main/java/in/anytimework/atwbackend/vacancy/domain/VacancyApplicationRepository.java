package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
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
     * Whether this application is an assignment that is active right now: {@code status} matches and
     * {@code assignmentEndedAt} is still null. A query every time, so it reads the database, never an entity already
     * loaded in the caller's persistence context. Backs {@code VacancyAssignmentLookupService#isActive} (plan §18
     * AO-Q3), which a check-in calls once more just before it saves.
     */
    boolean existsByIdAndStatusAndAssignmentEndedAtIsNull(UUID id, VacancyApplicationStatus status);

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
     * on-demand "close out missed days" batch job (it needs to enumerate every assignment that might have
     * unprocessed facts; the payroll sweep used it too until payroll redesign step 1f, which gave it its own
     * work list, {@link #findIdsToSweep}). Deliberately unbounded/unpaginated:
     * a background/system job, not an end-user-facing listing - revisit with pagination if the
     * active-assignment count ever grows large enough to matter. Merged in from the former, separate
     * {@code VacancyAttendanceAssignmentRepository} (a second repository interface over this same entity,
     * created to avoid a concurrent-edit collision on this file during an earlier phase - see this
     * interface's own class Javadoc on reusing the same repository bean once that concurrency window closed).
     */
    @Query("select a.id from VacancyApplication a where a.status = :status and a.assignmentEndedAt is null")
    List<UUID> findIdsByStatusAndAssignmentEndedAtIsNull(@Param("status") VacancyApplicationStatus status);

    /**
     * The worker of every currently-active assignment on any of these vacancies - {@code status} matches and
     * {@code assignmentEndedAt} is still null, the same predicate as every other "active assignment" read in this
     * interface (callers pass {@code ACCEPTED}) - as plain values, no entity loaded. Backs payroll's
     * {@code RunningVacancyLookup} (payroll redesign step 2d: the change impact previews and change notices count
     * these workers). The caller keeps each IN list to at most 1,000 vacancy ids.
     */
    @Query("select a.vacancyId as vacancyId, a.workerId as workerId from VacancyApplication a "
            + "where a.vacancyId in :vacancyIds and a.status = :status and a.assignmentEndedAt is null")
    List<AssignedWorkerRow> findWorkerIdsByVacancyIdInAndStatusAndAssignmentEndedAtIsNull(
            @Param("vacancyIds") Collection<UUID> vacancyIds, @Param("status") VacancyApplicationStatus status);

    /** One row of {@link #findWorkerIdsByVacancyIdInAndStatusAndAssignmentEndedAtIsNull}. */
    interface AssignedWorkerRow {
        UUID getVacancyId();

        UUID getWorkerId();
    }

    /**
     * The payroll sweep's work list (payroll redesign step 1f): the id of every {@code ACCEPTED} assignment whose
     * payroll is not settled yet ({@code payroll_settled_at IS NULL}), in id order. Backs
     * {@code VacancyAssignmentLookupService#findAssignmentIdsToSweep}.
     *
     * <p>Native SQL on purpose: its WHERE is, word for word, the predicate of the V75 partial index
     * {@code idx_vacancy_application_to_sweep (id) WHERE status = 'ACCEPTED' AND payroll_settled_at IS NULL}, so
     * Postgres can always answer it from that small index, already in id order. (With the status passed as a bound
     * parameter instead, a cached "generic" query plan cannot prove the index applies.) Same "the literal mirrors the
     * partial index" approach as {@code MinimumWageRateRepository#findCurrentRateIds}. Unpaged: a background job's
     * list, not a screen.</p>
     */
    @Query(value = """
            SELECT id
            FROM vacancy_application
            WHERE status = 'ACCEPTED' AND payroll_settled_at IS NULL
            ORDER BY id
            """, nativeQuery = true)
    List<UUID> findIdsToSweep();

    /**
     * The vacancy one application belongs to, read as a plain value WITHOUT loading the application entity. Lets
     * {@code VacancyAssignmentLookupServiceImpl#markPayrollSettled} lock the parent vacancy row first and only then
     * load the application, so it never works on a copy read before the lock (see that method's Javadoc).
     */
    @Query("select a.vacancyId from VacancyApplication a where a.id = :id")
    Optional<UUID> findVacancyIdById(@Param("id") UUID id);

    /**
     * Reopens payroll on one vacancy's running assignments (payroll redesign step 1f): clears
     * {@code payroll_settled_at} on every {@code ACCEPTED} assignment of the vacancy that has not ended, in ONE
     * UPDATE. Called by {@code VacancyService.update} when the vacancy's end date moves later, so the payroll sweep
     * comes back and credits the added days. Returns how many rows changed.
     *
     * <p>A bulk JPQL update skips Hibernate's automatic version and audit stamps, so this bumps {@code version} and
     * sets {@code updatedAt} itself (same approach as {@code PayStructureRepository#bumpRevision}): a copy of one of
     * these rows loaded before this ran can then not be saved over it (its optimistic-lock check fails loudly instead
     * of quietly writing the old marker back). Only rows that are actually settled are touched.</p>
     *
     * <p>{@code flushAutomatically}: the caller's pending changes (the vacancy's new end date, and any worker the same
     * update just ended for {@code EXTENSION_CONFLICT}) reach the database first, so the WHERE sees them. Not
     * {@code clearAutomatically}: that would detach the vacancy entity the caller still uses to build its response,
     * and the caller never writes one of these application rows again in the same transaction.</p>
     */
    @Modifying(flushAutomatically = true)
    @Query("update VacancyApplication a set a.payrollSettledAt = null, a.version = a.version + 1, a.updatedAt = :now "
            + "where a.vacancyId = :vacancyId and a.status = :status and a.assignmentEndedAt is null "
            + "and a.payrollSettledAt is not null")
    int clearPayrollSettledOfRunningAssignments(@Param("vacancyId") UUID vacancyId,
                                                @Param("status") VacancyApplicationStatus status,
                                                @Param("now") Instant now);
}
