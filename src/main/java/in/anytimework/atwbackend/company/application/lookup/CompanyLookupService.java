package in.anytimework.atwbackend.company.application.lookup;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Minimal, read-only existence/summary lookup for other modules (vacancy/attendance/billing/... in
 * the future) to depend on, mirroring {@code masterdata.application.lookup}'s *LookupService split -
 * this package, not the full {@code company.application.CompanyService}, is the one sanctioned
 * cross-module entry point into this module (see this package's {@code package-info.java}).
 *
 * <p>Deliberately has no {@code list()} - unlike masterdata's small, dropdown-sized reference lists
 * (industries, designations), the number of companies is expected to grow without bound, so
 * "load every company" is never a safe operation to expose here.</p>
 *
 * <p>{@link #isActive} and {@link #addressStateIdIfBelongsToCompany} were added for the vacancy
 * module's real need to gate "is this company still ACTIVE before accepting a new posting" and to
 * resolve a posting address's state for the applicable minimum wage rate (the real caller
 * {@link CompanySummary}'s own Javadoc anticipated) - both answer with a plain boolean/UUID rather
 * than ever exposing {@code CompanyStatus}/{@code CompanyAddress} themselves across the module
 * boundary, same reasoning {@link CompanySummary} already documents for its own shape.</p>
 *
 * <p>{@link #noticeContacts} and {@link #addressStateIds} (payroll redesign step 2d) serve payroll's change notices
 * and change impact previews: both read many companies or addresses in a few batch queries, never one per id.</p>
 */
public interface CompanyLookupService {

    CompanySummary get(UUID id);

    /**
     * Batch lookup for whatever of {@code ids} currently exist (and are not soft-deleted, same as
     * {@link #get}) - omits any id that doesn't resolve instead of throwing, so a caller resolving many
     * ids at once (e.g. the vacancy module batch-naming a page of postings) can't have one soft-deleted
     * or missing company poison a shared read transaction the way calling {@link #get} per-id in a loop
     * would: {@code get}'s {@code ResourceNotFoundException}, thrown from this bean's own
     * {@code @Transactional} boundary, marks the CALLER's ambient transaction rollback-only the instant
     * it propagates out - even if the caller catches it and substitutes a fallback name, the shared
     * transaction is already poisoned and fails with {@code UnexpectedRollbackException} at commit.
     */
    Map<UUID, CompanySummary> getExisting(Collection<UUID> ids);

    boolean exists(UUID id);

    /**
     * {@code true} only if the company exists and its current status is ACTIVE. {@code false} for a
     * non-existent (or soft-deleted) id - never throws {@code ResourceNotFoundException}; "not active"
     * and "not found" are the same answer to a caller that only wants to gate on this.
     */
    boolean isActive(UUID companyId);

    /**
     * {@code true} only if the company exists and is still PENDING_VERIFICATION (a new company, never approved yet).
     * The partner module's gate for "a partner can onboard only a NEW company". {@code false} for a non-existent or
     * soft-deleted id - never throws, same convention as {@link #isActive}, and never exposes {@code CompanyStatus}.
     */
    boolean isPendingVerification(UUID companyId);

    /**
     * Pure ownership check: {@code true} only if {@code addressId} is a real, non-deleted address
     * belonging to {@code companyId} - regardless of whether the address's own {@code stateId} happens
     * to be set. Use this, not {@link #addressStateIdIfBelongsToCompany}, whenever all a caller needs
     * is "does this address belong to this company" (e.g. {@code VacancyService.create}'s validation) -
     * {@link #addressStateIdIfBelongsToCompany} can return empty for a genuine match too (see its own
     * Javadoc), which would wrongly read as "doesn't belong" if used for an ownership-only check.
     */
    boolean addressBelongsToCompany(UUID companyId, UUID addressId);

    /**
     * Validates that {@code addressId} is a real, non-deleted address belonging to {@code companyId}
     * and, if so, returns its {@code stateId} (nullable on the address itself, so still possibly
     * empty even for a genuine match). Empty if the address doesn't exist (including if it was
     * soft-deleted) or belongs to a different company - lets a caller check ownership and read the one
     * field it needs in a single round trip, without a cross-module JPA relationship into
     * {@code CompanyAddress}. A caller that only needs the ownership check itself, not the stateId,
     * should use {@link #addressBelongsToCompany} instead - it cannot produce a false "doesn't belong"
     * for a genuine match whose stateId is simply unset.
     */
    Optional<UUID> addressStateIdIfBelongsToCompany(UUID companyId, UUID addressId);

    /**
     * Who to email about a payroll change, for each of {@code companyIds} (payroll's change notices go to each
     * affected company's OWNER, owner decision 26 Dec 2026): the company's name and its OWNER login's name and email.
     * Only an ACTIVE company (not deleted) whose OWNER login is ACTIVE and not deleted is in the map; every other id
     * is left out, never an error, so the caller can count the companies it has no one to email at. Should a company
     * ever have more than one such owner, the earliest created is used. Reads in batches of at most 1,000 ids.
     */
    Map<UUID, CompanyNoticeContact> noticeContacts(Collection<UUID> companyIds);

    /**
     * The state of each of {@code addressIds}, by address id, for the addresses that exist (not deleted) and have a
     * state; every other id is left out. The batch read payroll's minimum wage change preview needs (payroll redesign
     * step 2d): unlike {@link #addressStateIdIfBelongsToCompany} it checks no ownership, because the caller already
     * holds each vacancy's own address id. Reads in batches of at most 1,000 ids.
     */
    Map<UUID, UUID> addressStateIds(Collection<UUID> addressIds);
}
