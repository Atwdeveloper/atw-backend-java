package in.anytimework.atwbackend.payroll.application.lookup;


import java.math.BigDecimal;
import java.util.UUID;

/**
 * One deduction a credit may take - what {@link DeductionLookupService#dueFor} returns, never the full
 * {@code WorkerDeduction} row. {@code reason} is included because the earning calendar's own transparency requirement
 * (governing spec Sec 5.6: "each deduction with its reason") needs it displayed alongside the amount.
 *
 * <p>{@code amount}: for a recurring deduction, the per-day amount; for a one-time one, what it still owes (its amount
 * less what earlier credits took), so a credit that takes all of it has fully recovered it
 * ({@link DeductionLookupService#markFullyRecovered}). The walls may still let only part of it through.</p>
 *
 * <p>{@code deductionTypeName} is the type's CURRENT name (V71): a renamed type shows its new name on old credits
 * too, because nothing copies the name onto them.</p>
 */
public record DeductionAmount(UUID deductionId, UUID deductionTypeId, String deductionTypeName, BigDecimal amount,
                              boolean recurring, String reason) {
}
