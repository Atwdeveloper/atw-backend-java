package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.domain.DeductionType;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One deduction to apply against a single payroll credit - the per-credit shape {@link
 * DeductionLookupService#activeDeductionsFor} returns, never the full {@code WorkerDeduction} row (same
 * "flattened, denormalized, answers only what a consumer needs" reasoning as {@code
 * VacancyAssignmentSummary}'s own Javadoc). {@code reason} is included because the earning calendar's own
 * transparency requirement (governing spec Sec 5.6: "each deduction with its reason") needs it displayed
 * alongside the amount, not just the type.
 *
 * <p>{@code recurring} was ADDED this phase (the payroll-credit engine's own addition - the deductions
 * feature itself did not need it, since {@code activeDeductionsFor} already filters correctly without
 * exposing it): the engine must call {@link DeductionLookupService#markApplied} exactly once per
 * ONE_TIME deduction consumed, and NEVER for a RECURRING one (that throws {@code IllegalStateException} -
 * see that method's own Javadoc), so a caller needs this flag to know which is which without re-deriving
 * it from {@code appliedAt}'s own nullability (a RECURRING row's {@code appliedAt} is always null too,
 * so nullability alone can't tell the two apart).</p>
 */
public record DeductionAmount(UUID deductionId, DeductionType type, BigDecimal amount, boolean recurring, String reason) {
}
