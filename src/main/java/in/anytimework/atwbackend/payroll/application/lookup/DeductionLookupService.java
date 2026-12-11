package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The single, cross-module-safe seam the payroll-credit engine depends on to read which worker deductions
 * apply to one specific day's payroll credit (governing spec Sec 5.6) - mirrors {@code
 * VacancyAssignmentLookupService}/{@code WorkerLookupService}'s "narrow lookup interface, never a JPA
 * relationship or direct repository access across the module boundary" convention, even though the caller
 * here happens to be a sibling module built on this same codebase rather than a genuinely different team's
 * service.
 *
 * <p><strong>Exactly ONE Spring bean implements this interface</strong> ({@code
 * DeductionLookupServiceImpl}, backed by the real {@code WorkerDeductionRepository}) - a deliberate,
 * learned fix from an integration gap in the immediately-prior Attendance phase, where a similar seam was
 * left as an always-false placeholder bean and never actually wired to its real implementation until a
 * later fix pass caught it. There is no placeholder/stub step to remember later for this one.</p>
 */
public interface DeductionLookupService {

    /**
     * Every deduction that should be applied against ONE specific day's payroll credit for {@code
     * workerId} at {@code companyId}:
     * <ul>
     *   <li>every ONE_TIME ({@code recurring = false}) deduction not yet consumed by an earlier credit
     *       (see {@link #markApplied}) - at most ONCE, ever, across this worker's whole history at this
     *       company;</li>
     *   <li>every RECURRING deduction - applied again on EVERY eligible credit, for as long as the worker
     *       keeps generating attendance-driven credits at this company (see {@code WorkerDeduction}'s own
     *       class Javadoc for why no separate "still active" flag exists - the assignment simply ending is
     *       what stops this).</li>
     * </ul>
     * Both groups are additionally restricted to {@code NOT_REQUIRED}/{@code APPROVED} {@code
     * approvalStatus} - never {@code PENDING_APPROVAL}/{@code REJECTED} (an unapproved CUSTOM deduction
     * must never silently reduce anyone's pay), and to a deduction created on or before {@code
     * creditDate} (a deduction must never apply retroactively to a credit that happened before it even
     * existed, if the caller ever reprocesses a past date).
     *
     * <p>{@code creditDate} defaults to today (the caller's clock) if {@code null}, same convention as
     * every other {@code *LookupServiceImpl.resolve}-style method in this codebase.</p>
     *
     * <p>Empty, never throws, for a worker+company pair with no deductions on file at all.</p>
     */
    List<DeductionAmount> activeDeductionsFor(UUID workerId, UUID companyId, LocalDate creditDate);

    /**
     * Marks a ONE_TIME deduction as consumed by the credit that just applied it - the caller (the payroll
     * engine's own sweep) calls this exactly once, immediately after it actually uses a {@link
     * DeductionAmount} {@link #activeDeductionsFor} returned for a {@code recurring = false} row, so the
     * SAME one-time deduction is never returned by {@link #activeDeductionsFor} again for a later credit.
     *
     * <p>Never call this for a RECURRING deduction - it has no "already used" concept (see {@code
     * WorkerDeduction#appliedAt}'s own Javadoc); doing so throws {@link IllegalStateException}, a
     * programming-error assertion, not a caller-facing business rejection.</p>
     *
     * @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException if {@code deductionId} doesn't exist
     */
    void markApplied(UUID deductionId);
}
