package in.anytimework.atwbackend.vacancy.application.lookup;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The single, read-only cross-module lookup for other modules (attendance, payroll, and whatever else
 * needs it later) to resolve a {@code vacancy_application_id} into the assignment/Vacancy detail they
 * need, and to expand a vacancy/worker/company id into the {@code vacancy_application_id}s under it, or
 * every currently-active assignment platform-wide - never a {@code list()} of every application ever
 * (unbounded; same reasoning {@code company.application.lookup.CompanyLookupService}/{@code
 * worker.application.lookup.WorkerLookupService} already document for their own modules), only these
 * narrowly-scoped expansions, each bounded by a realistic real-world cardinality.
 */
public interface VacancyAssignmentLookupService {

    /** @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException if {@code vacancyApplicationId} doesn't exist */
    VacancyAssignmentSummary get(UUID vacancyApplicationId);

    /** {@code false} for a non-existent id - never throws, for a caller that only wants to gate on this. */
    boolean exists(UUID vacancyApplicationId);

    /**
     * Whether the assignment is active right now (ACCEPTED and not ended), read fresh from the database on every call,
     * never from an entity already loaded in the caller's transaction (plan §18 AO-Q3). A check-in asks it once more
     * just before it saves, after the face check: an ending that committed while the worker was being verified then
     * refuses the check-in instead of opening a day on an ended assignment. {@code false} for an unknown id; never
     * throws.
     */
    boolean isActive(UUID vacancyApplicationId);

    /**
     * Batch form of {@link #get} - exactly TWO queries regardless of how many ids are given (one for the
     * {@code vacancy_application} rows, one for their distinct owning {@code Vacancy} rows), never one per
     * id. An id with no matching row is simply absent from the result (a caller falls back to a generic
     * label), never throws.
     */
    Map<UUID, VacancyAssignmentSummary> getAll(Collection<UUID> vacancyApplicationIds);

    /** Every application/assignment id ever recorded against one vacancy posting (any era/status). Empty, never throws, for an unknown vacancyId. */
    List<UUID> applicationIdsForVacancy(UUID vacancyId);

    /** Every application/assignment id a given worker has ever had, across every vacancy. Empty, never throws, for an unknown workerId. */
    List<UUID> applicationIdsForWorker(UUID workerId);

    /** Every application/assignment id under any vacancy posting belonging to one company. Empty, never throws, for an unknown companyId. */
    List<UUID> applicationIdsForCompany(UUID companyId);

    /**
     * Every currently-active assignment's id, platform-wide - backs the attendance module's on-demand
     * "close out missed days" batch job. (The payroll credit sweep used it too until payroll redesign step 1f; it
     * now reads {@link #findAssignmentIdsToSweep}, which also keeps finished assignments until they are settled.)
     * Deliberately unbounded/unpaginated - a background/system job, not an end-user-facing listing.
     */
    List<UUID> findActiveAssignmentIds();

    /**
     * The payroll credit sweep's work list (payroll redesign step 1f): the id of every ACCEPTED assignment whose
     * payroll is not settled yet ({@code payroll_settled_at} is null), ordered by id. That is every active assignment,
     * plus every finished one (ended, or its vacancy's end date has passed) that may still have days to credit or an
     * unpaid-trial credit to release or forfeit. Once the sweep has finished with an assignment it calls
     * {@link VacancyAssignmentEndingService#markPayrollSettled}, which drops it from this list for good (a vacancy
     * whose end date has passed can't be extended, plan §18 BC-1). Served by the V75 partial index
     * {@code idx_vacancy_application_to_sweep}, so it stays fast however many settled assignments pile up.
     * Unbounded/unpaginated like {@link #findActiveAssignmentIds}: a background job's list, not a screen.
     */
    List<UUID> findAssignmentIdsToSweep();
}
