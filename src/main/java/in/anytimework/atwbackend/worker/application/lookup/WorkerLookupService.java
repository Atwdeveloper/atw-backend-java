package in.anytimework.atwbackend.worker.application.lookup;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Minimal, read-only existence/summary lookup for other modules (attendance/payroll/vacancy/... in the
 * future) to depend on, mirroring {@code company.application.lookup.CompanyLookupService}'s shape -
 * this package, not {@code worker.application.WorkerService} or anything in {@code worker.domain}, is
 * the one sanctioned cross-module entry point into this module for a worker's own identity/status (see
 * this package's own {@code package-info.java}).
 *
 * <p>Deliberately has no {@code list()} - same reasoning as {@code CompanyLookupService}: the number of
 * workers is expected to grow without bound, so "load every worker" is never a safe operation to expose
 * here.</p>
 */
public interface WorkerLookupService {

    /**
     * @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException if {@code workerId}
     *         doesn't exist, or belongs to a soft-deleted worker - the two are indistinguishable at this
     *         layer, since {@code Worker}'s own {@code @SQLRestriction} already hides a soft-deleted row
     *         from every query {@code WorkerRepository} can run, {@code findById} included (see that
     *         entity's class-level Javadoc).
     */
    WorkerSummary get(UUID workerId);

    /** {@code false} for a non-existent id or a soft-deleted worker - same {@code @SQLRestriction} reasoning as {@link #get}. */
    boolean exists(UUID workerId);

    /**
     * Batch form of {@link #get} - one {@code findAllById} query, never one per id (consumed by the
     * uniform module's admin order list, to resolve worker display names for a whole page at once,
     * mirroring {@code vacancy.application.lookup.VacancyAssignmentLookupService#getAll}'s identical
     * batching). An id with no matching (or soft-deleted) worker is simply absent from the result, never
     * throws.
     */
    Map<UUID, WorkerSummary> getAll(Collection<UUID> workerIds);

    /**
     * {@code true} only if the worker exists, is not soft-deleted, and its current status is ACTIVE.
     * {@code false} for a non-existent, soft-deleted, or merely-not-(or-no-longer)-ACTIVE worker - never
     * throws {@code ResourceNotFoundException}; "not active" and "not found" are the same answer to a
     * caller that only wants to gate on this (mirrors {@code CompanyLookupService#isActive}'s exact
     * reasoning).
     */
    boolean isActive(UUID workerId);

    /**
     * {@code true} only if the worker exists and is still REGISTERED or KYC_PENDING (signed up, never ACTIVE yet).
     * The partner module's gate for "a partner can onboard only a NEW worker" - answered as a boolean so no other
     * module needs {@code WorkerStatus} itself. {@code false} for a non-existent or soft-deleted id, never throws
     * (same convention as {@link #isActive}).
     */
    boolean isOnboarding(UUID workerId);

    /**
     * {@code workerId}'s UAN/ESIC numbers - from this phase, read by the payroll module's anomaly
     * detector (missing-UAN/missing-ESIC worklist entries) and its ECR/ESIC report. Empty (not a summary
     * with two null fields) when this worker has no {@code worker_statutory_detail} row at ALL yet -
     * lets a caller tell "never recorded anything" apart from "recorded one of the two, not the other"
     * if it ever needs to, though today's only callers treat both the same way (each field independently
     * null or not). Never throws for an unknown/soft-deleted worker - returns empty, same "not found
     * reads as absent" convention {@link #isActive} documents for itself.
     */
    Optional<WorkerStatutorySummary> statutoryDetail(UUID workerId);

    /**
     * A worker's payroll facts (date of birth, whether a UAN / ESIC number is on file), read without decrypting
     * anything; payroll reads this once per credit day. A soft-deleted worker is still found: payroll owes them for
     * the days worked before the deletion.
     *
     * @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException if the worker id never existed
     */
    WorkerPayrollProfile payrollProfile(UUID workerId);

    /**
     * Several workers' statutory numbers (decrypted) in one query, for the ECR/ESIC report; a worker with no row on file
     * is left out.
     */
    Map<UUID, WorkerStatutorySummary> statutoryDetails(Collection<UUID> workerIds);

    /**
     * {@code workerId}'s mobile number, email, and CURRENT/PERMANENT addresses (city/state resolved to
     * names) - first consumer: the uniform module's order detail, so the admin dispatching an order can
     * see where and how to reach the worker. Read live from the worker profile on every call, never a
     * snapshot. Empty for an unknown or soft-deleted worker (same "not found reads as absent" convention
     * as {@link #statutoryDetail}); never throws for that case.
     */
    Optional<WorkerContactSummary> contactDetail(UUID workerId);

    /**
     * Where {@code workerId}'s pay goes: their bank row, for the wallet's withdrawals (wallet build D5). One query.
     *
     * <ul>
     *   <li>It reads the bank row even for a soft-deleted worker: earned pay is never withheld, and deleting a worker
     *       keeps their bank row.</li>
     *   <li>It is empty when the worker has no bank row (an unknown id included).</li>
     *   <li>It never throws.</li>
     *   <li>The account number is decrypted, so callers never log it (the record's {@code toString} masks it).</li>
     * </ul>
     */
    Optional<WorkerPayoutAccount> payoutAccount(UUID workerId);
}
