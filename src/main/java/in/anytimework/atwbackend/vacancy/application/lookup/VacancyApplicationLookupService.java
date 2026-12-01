package in.anytimework.atwbackend.vacancy.application.lookup;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Minimal, read-only lookup for other modules (attendance first; payroll/billing later) to resolve a
 * {@code vacancy_application_id} into the detail they need, and to expand a vacancy/worker/company id
 * into the {@code vacancy_application_id}s under it - never a {@code list()} of every application
 * (unbounded, same reasoning {@code company.application.lookup.CompanyLookupService} and {@code
 * worker.application.lookup.WorkerLookupService} already document for their own modules), only these
 * narrowly-scoped expansions, each bounded by a realistic real-world cardinality (one vacancy's
 * headcount history, one worker's lifetime assignment count, one company's total historical workforce).
 */
public interface VacancyApplicationLookupService {

    /**
     * @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException if {@code vacancyApplicationId} doesn't exist
     */
    VacancyApplicationSummary get(UUID vacancyApplicationId);

    /** {@code false} for a non-existent id - never throws, for a caller that only wants to gate on this (mirrors every other lookup's identical {@code exists} convention). */
    boolean exists(UUID vacancyApplicationId);

    /**
     * Batch form of {@link #get} - exactly TWO queries regardless of how many ids are given (one for the
     * {@code vacancy_application} rows, one for their distinct owning {@code Vacancy} rows), never one
     * per id. Built for a paginated report row resolving "which vacancy/worker/company does this
     * attendance row belong to" for a whole page at once - an id with no matching row is simply absent
     * from the result (a caller falls back to a generic label, same tolerant contract as {@code
     * AdminActorLookupService#findNames}), never throws.
     */
    Map<UUID, VacancyApplicationSummary> getAll(Collection<UUID> vacancyApplicationIds);

    /** Every application/assignment id ever recorded against one vacancy posting (any era/status) - e.g. the attendance module's "report for this whole vacancy" filter. Empty, never throws, for an unknown vacancyId. */
    List<UUID> applicationIdsForVacancy(UUID vacancyId);

    /** Every application/assignment id a given worker has ever had, across every vacancy - e.g. "this worker's attendance this month" regardless of which assignment covered a given day. Empty, never throws, for an unknown workerId. */
    List<UUID> applicationIdsForWorker(UUID workerId);

    /** Every application/assignment id under any vacancy posting belonging to one company - e.g. "this company's attendance today" across all its vacancies. Empty, never throws, for an unknown companyId. */
    List<UUID> applicationIdsForCompany(UUID companyId);
}
