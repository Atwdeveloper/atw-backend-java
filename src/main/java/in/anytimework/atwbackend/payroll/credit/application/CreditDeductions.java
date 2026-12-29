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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The worker's deductions on a credit (spec §9.1 step 3). The walls are the old engine's: the deductions due on the
 * day may never take more than {@code MAX_TOTAL_DEDUCTION_PERCENT} of the day's wages nor, while {@code MIN_WAGE_WALL}
 * is On, bring the day below the minimum wage. When capped, every deduction line is scaled down and the last one takes
 * the rounding remainder, so the lines add up to exactly what was applied; no line ever takes more than its deduction
 * asked for.
 *
 * <p>Since the deduction fix (plan §18 AX) a deduction belongs to one vacancy assignment and is read only when that
 * assignment is credited ({@link DeductionLookupService#dueFor}, which locks the rows until the credit's transaction
 * ends):</p>
 * <ul>
 *   <li>A one-time deduction asks for what it still owes. When the walls let only part through, the rest stays owed and
 *       the next credit takes it (carry forward); the credit that takes the last of it marks it fully recovered.</li>
 *   <li>A recurring deduction is charged once per worked day; a day the walls cut is not made up later.</li>
 * </ul>
 *
 * <p>A correction credit takes and refunds no deductions (plan §18 AS, Q13): it only asks how far the walls reach on the
 * corrected day ({@link #maxAllowedOn}, {@link #wallTextOn}), with the same arithmetic as {@link #take}, to warn staff
 * when the deductions the original took no longer fit.</p>
 *
 * <p>Runs inside the caller's transaction: if the credit fails, nothing it did here is kept.</p>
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
     * Works out the deductions one credit of the assignment takes: what is due on the date (a recurring one not yet
     * charged that day), cut by the walls. The lines are saved by {@link #save} once the credit has an id.
     *
     * @param wages            the day's wages the walls are measured on (what goes to the wallet before deductions)
     * @param minimumWageFloor the day's minimum wage (the engine's floor)
     */
    Applied take(UUID vacancyApplicationId, UUID workerId, LocalDate date, BigDecimal wages,
                 BigDecimal minimumWageFloor) {
        List<DeductionAmount> deductions = deductionLookup.dueFor(vacancyApplicationId, workerId, date).stream()
                .filter(d -> !d.recurring() || !lines.existsRecurringOn(d.deductionId(), date))
                .toList();
        if (deductions.isEmpty()) {
            return Applied.NONE;
        }
        BigDecimal requested = deductions.stream().map(DeductionAmount::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        Walls walls = wallsOn(date);
        BigDecimal applied = requested.min(walls.maxAllowed(wages, minimumWageFloor));
        return new Applied(deductions, requested, applied, walls.text());
    }

    /**
     * The most the walls in force on {@code date} let a day's deductions take, with exactly {@link #take}'s formula:
     * at most {@code MAX_TOTAL_DEDUCTION_PERCENT} of the wages and, while {@code MIN_WAGE_WALL} is On, never below the
     * minimum wage; never below zero. A correction (plan §18 AS, Q13) takes and refunds no deductions, so it uses this
     * to tell staff when the corrected day no longer leaves room for the deductions its original took
     * ({@code DEDUCTION_OVER_WALL}).
     *
     * @param wages            the day's wages the walls are measured on (what goes to the wallet before deductions)
     * @param minimumWageFloor the day's minimum wage (the engine's floor)
     */
    BigDecimal maxAllowedOn(LocalDate date, BigDecimal wages, BigDecimal minimumWageFloor) {
        return wallsOn(date).maxAllowed(wages, minimumWageFloor);
    }

    /**
     * The walls in force on {@code date} in words, as {@link #take} names them: {@code minimum-wage/50%-of-wages wall},
     * or {@code 50%-of-wages wall} while the minimum-wage wall is Off.
     */
    String wallTextOn(LocalDate date) {
        return wallsOn(date).text();
    }

    /** The two walls' settings in force on {@code date}. */
    private Walls wallsOn(LocalDate date) {
        BigDecimal maxPercent = settings.getNumber(PayrollSettingKey.MAX_TOTAL_DEDUCTION_PERCENT, date);
        boolean minimumWageWallOn = "ON".equals(settings.getChoice(PayrollSettingKey.MIN_WAGE_WALL, date));
        return new Walls(maxPercent, minimumWageWallOn);
    }

    /**
     * Saves the credit's deduction lines, and marks each one-time deduction whose line takes all it still owed as fully
     * recovered (one that got less stays owed for the next credit).
     */
    void save(UUID creditId, Applied applied) {
        if (applied.deductions().isEmpty() || applied.applied().signum() == 0) {
            return;
        }
        List<DeductionAmount> list = applied.deductions();
        List<BigDecimal> amounts = allocate(applied);
        for (int i = 0; i < list.size(); i++) {
            DeductionAmount d = list.get(i);
            BigDecimal amount = amounts.get(i);
            if (amount.signum() > 0) {
                lines.save(new PayrollCreditDeduction(creditId, d.deductionId(), amount));
            }
            if (!d.recurring() && amount.compareTo(d.amount()) >= 0) {
                deductionLookup.markFullyRecovered(d.deductionId());
            }
        }
    }

    /**
     * After an unpaid trial's HELD credits are forfeited: the one-time deductions they took part of are owed again (a
     * forfeited credit is never paid). Recurring charges on a forfeited day are not made up.
     */
    void reopenAfterForfeit(List<UUID> forfeitedCreditIds) {
        deductionLookup.reopenAfterForfeit(forfeitedCreditIds);
    }

    /**
     * Each deduction's share of what the walls let through. Not capped: each takes its whole amount. Capped: each but
     * the last takes its amount × applied ÷ requested (rounded to the money scale) and the last takes what is left, so
     * the shares add up to exactly the applied total. Rounding can't push a share outside zero..its amount: a difference
     * that would is moved to the earlier lines, last first (a fraction of a paisa, and only in rare cases).
     */
    static List<BigDecimal> allocate(Applied applied) {
        List<DeductionAmount> list = applied.deductions();
        List<BigDecimal> shares = new ArrayList<>(list.size());
        if (!applied.capped()) {
            list.forEach(d -> shares.add(d.amount()));
            return shares;
        }
        int last = list.size() - 1;
        BigDecimal sum = BigDecimal.ZERO;
        for (int i = 0; i < last; i++) {
            BigDecimal share = list.get(i).amount().multiply(applied.applied())
                    .divide(applied.requested(), PayCalculator.MONEY_SCALE, RoundingMode.HALF_UP)
                    .min(list.get(i).amount());
            shares.add(share);
            sum = sum.add(share);
        }
        BigDecimal lastShare = applied.applied().subtract(sum).max(BigDecimal.ZERO).min(list.get(last).amount());
        shares.add(lastShare);
        BigDecimal difference = applied.applied().subtract(sum.add(lastShare));
        for (int i = last; i >= 0 && difference.signum() != 0; i--) {
            BigDecimal share = shares.get(i);
            BigDecimal move = difference.signum() > 0
                    ? difference.min(list.get(i).amount().subtract(share))
                    : difference.max(share.negate());
            shares.set(i, share.add(move));
            difference = difference.subtract(move);
        }
        return shares;
    }

    /**
     * The walls in force on one date: the ONE place their arithmetic lives, shared by {@link #take},
     * {@link #maxAllowedOn} and {@link #wallTextOn}.
     *
     * @param maxPercent        {@code MAX_TOTAL_DEDUCTION_PERCENT}
     * @param minimumWageWallOn whether {@code MIN_WAGE_WALL} is On
     */
    private record Walls(BigDecimal maxPercent, boolean minimumWageWallOn) {

        /** The most deductions may take from these wages: the percent wall, and the minimum-wage wall when On. */
        BigDecimal maxAllowed(BigDecimal wages, BigDecimal minimumWageFloor) {
            BigDecimal byPercent = wages.multiply(maxPercent)
                    .divide(HUNDRED, PayCalculator.MONEY_SCALE, RoundingMode.HALF_UP);
            BigDecimal maxAllowed = minimumWageWallOn
                    ? wages.subtract(minimumWageFloor).max(BigDecimal.ZERO).min(byPercent)
                    : byPercent;
            return maxAllowed.max(BigDecimal.ZERO);
        }

        /** {@code minimum-wage/50%-of-wages wall}, or {@code 50%-of-wages wall} while the minimum-wage wall is Off. */
        String text() {
            String percent = maxPercent.stripTrailingZeros().toPlainString() + "%-of-wages wall";
            return minimumWageWallOn ? "minimum-wage/" + percent : percent;
        }
    }

    /**
     * The deductions of one credit.
     *
     * @param deductions the deductions due, oldest first; a one-time one's amount is what it still owes
     * @param requested  what they add up to
     * @param applied    what the walls let through
     * @param wallText   which walls were in force (for the DEDUCTION_CAPPED anomaly)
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
