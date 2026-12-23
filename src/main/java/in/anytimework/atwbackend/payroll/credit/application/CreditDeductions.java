package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeduction;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The worker's deductions on a credit (spec §9.1 step 3). The walls are the old engine's: the deductions active on the
 * day may never take more than {@code MAX_TOTAL_DEDUCTION_PERCENT} of the day's wages nor, while {@code MIN_WAGE_WALL}
 * is On, bring the day below the minimum wage. When capped, every deduction line is scaled down and the last one takes
 * the rounding remainder, so the lines add up to exactly what was applied.
 *
 * <ul>
 *   <li>A one-time deduction is claimed atomically before it is counted ({@link DeductionLookupService#claimOneTime}),
 *       so two credits made at the same moment can't both take it. Once counted it is used up, even when the walls
 *       cut it down (there is no partial use, as before).</li>
 *   <li>A recurring deduction is charged once per day at a company: a worker on two assignments of the same company
 *       who works both on one day pays it on the first credit only.</li>
 * </ul>
 *
 * <p>Runs inside the caller's transaction: if the credit fails, the claims roll back with it.</p>
 */
@Component
class CreditDeductions {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final DeductionLookupService deductionLookup;
    private final PayrollSettingLookup settings;
    private final PayrollCreditDeductionRepository lines;

    CreditDeductions(DeductionLookupService deductionLookup, PayrollSettingLookup settings,
                     PayrollCreditDeductionRepository lines) {
        this.deductionLookup = deductionLookup;
        this.settings = settings;
        this.lines = lines;
    }

    /**
     * Takes the deductions for one credit: claims its one-time deductions and works out what the walls let through.
     * The lines are saved by {@link #save} once the credit has an id.
     *
     * @param wages            the day's wages the walls are measured on (what goes to the wallet before deductions)
     * @param minimumWageFloor the day's minimum wage (the engine's floor)
     */
    Applied take(UUID workerId, UUID companyId, LocalDate date, BigDecimal wages, BigDecimal minimumWageFloor) {
        List<DeductionAmount> deductions = deductionLookup.activeDeductionsFor(workerId, companyId, date).stream()
                .filter(d -> d.recurring()
                        ? !lines.existsRecurringOn(d.deductionId(), date)
                        : deductionLookup.claimOneTime(d.deductionId()))
                .toList();
        if (deductions.isEmpty()) {
            return Applied.NONE;
        }
        BigDecimal requested = deductions.stream().map(DeductionAmount::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal maxPercent = settings.getNumber(PayrollSettingKey.MAX_TOTAL_DEDUCTION_PERCENT, date);
        boolean minimumWageWallOn = "ON".equals(settings.getChoice(PayrollSettingKey.MIN_WAGE_WALL, date));
        BigDecimal byPercent = percentOf(wages, maxPercent);
        BigDecimal maxAllowed = minimumWageWallOn
                ? wages.subtract(minimumWageFloor).max(BigDecimal.ZERO).min(byPercent)
                : byPercent;
        BigDecimal applied = requested.min(maxAllowed.max(BigDecimal.ZERO));
        return new Applied(deductions, requested, applied, wallText(maxPercent, minimumWageWallOn));
    }

    /** Saves the credit's deduction lines (the one-time deductions were claimed by {@link #take}). */
    void save(UUID creditId, Applied applied) {
        if (applied.deductions().isEmpty() || applied.applied().signum() == 0) {
            return;
        }
        boolean capped = applied.capped();
        BigDecimal remaining = applied.applied();
        List<DeductionAmount> list = applied.deductions();
        for (int i = 0; i < list.size(); i++) {
            DeductionAmount d = list.get(i);
            BigDecimal amount;
            if (!capped) {
                amount = d.amount();
            } else if (i == list.size() - 1) {
                amount = remaining;
            } else {
                amount = d.amount().multiply(applied.applied())
                        .divide(applied.requested(), PayCalculator.MONEY_SCALE, RoundingMode.HALF_UP);
                remaining = remaining.subtract(amount);
            }
            if (amount.signum() > 0) {
                lines.save(new PayrollCreditDeduction(creditId, d.deductionId(), amount));
            }
        }
    }

    private static BigDecimal percentOf(BigDecimal base, BigDecimal percent) {
        return base.multiply(percent).divide(HUNDRED, PayCalculator.MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /** {@code minimum-wage/50%-of-wages wall}, or {@code 50%-of-wages wall} while the minimum-wage wall is Off. */
    private static String wallText(BigDecimal maxPercent, boolean minimumWageWallOn) {
        String percent = maxPercent.stripTrailingZeros().toPlainString() + "%-of-wages wall";
        return minimumWageWallOn ? "minimum-wage/" + percent : percent;
    }

    /**
     * The deductions of one credit.
     *
     * @param requested what the active deductions add up to
     * @param applied   what the walls let through
     * @param wallText  which walls were in force (for the DEDUCTION_CAPPED anomaly)
     */
    record Applied(List<DeductionAmount> deductions, BigDecimal requested, BigDecimal applied, String wallText) {

        static final Applied NONE = new Applied(List.of(), BigDecimal.ZERO, BigDecimal.ZERO, null);

        Applied {
            deductions = List.copyOf(deductions);
        }

        boolean capped() {
            return requested.compareTo(applied) > 0;
        }
    }
}
