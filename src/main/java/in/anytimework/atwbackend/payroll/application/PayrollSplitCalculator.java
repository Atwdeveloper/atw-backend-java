package in.anytimework.atwbackend.payroll.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Set;

/**
 * Pure arithmetic for the Sec 2 component split and the Sec 2.4 50%-wage-test statutory-base add-back -
 * deliberately its own small, dependency-free class (no repository, no Spring bean, no lookup calls), the
 * SAME "no repository, no Spring bean, pure static methods" shape {@code VacancyCostCalculator} already
 * uses, so this chain is independently unit-testable without mocking anything. {@code VacancyCostCalculator}
 * itself was checked before writing this: it implements a DIFFERENT, simpler cost-PREVIEW model (rate/bonus/
 * EL/employer-PF/ESIC/gratuity as flat percentages of the raw {@code payRate}, no Basic/HRA/Conveyance split
 * at all) - this class is new logic entirely, not a reuse of that one.
 *
 * <p><strong>Every money value here is kept at {@link #SCALE} (6dp) - never rounded to 2dp.</strong> Sec 9.1:
 * "Daily figures are kept to the paisa and rounded once at month end, per worker, upward." Collapsing to
 * 2dp per credit (this codebase's usual money convention, e.g. {@code VacancyCostCalculator}'s own 2dp
 * rounding) would silently reintroduce the drift Sec 9.1 explicitly forbids - see {@code PayrollCredit}'s
 * own Javadoc for the same point made at the column-precision level.</p>
 *
 * <p><strong>Sec 2.4's matrix of wage-excluded components is NOT a new mechanism</strong> - this
 * class reuses the EXISTING {@code payroll.application.lookup.PayComponentLookupService#wageBaseExcludedComponentCodes}
 * (already built in an earlier phase for the minimum-wage hourly-equivalent check, V49) via
 * {@link #statutoryBase}'s {@code excludedComponentCodes} parameter - the same component catalog
 * ({@code HRA}/{@code CONVEYANCE}/{@code BONUS}/{@code EL}/{@code OVERTIME}, extended in V57 - see
 * V57's migration comment) answers BOTH the minimum-wage test and this statutory-base test, rather than
 * inventing a second, parallel constants mechanism for what Sec 3.1's own corrupted table would otherwise
 * have specified. Since payroll redesign step 1b that catalog is legacy and read-only ({@code legacy_*} tables,
 * no admin API), so the codes are fixed; step 1f replaces this calculator with the Pay Structure engine.</p>
 */
final class PayrollSplitCalculator {

    /** Generous precision kept all the way through a credit's life - see class Javadoc. */
    static final int SCALE = 6;

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal FIFTY = BigDecimal.valueOf(50);
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private PayrollSplitCalculator() {
    }

    /** The five components one credit's earning splits into - see Sec 2.1/2.2/2.3. */
    record ComponentSplit(BigDecimal basic, BigDecimal hra, BigDecimal conveyance, BigDecimal bonus, BigDecimal el) {

        /** Sum of all five - "total remuneration" for THIS credit, the Sec 2.4 add-back test's own denominator, regardless of whether bonus/EL were carved out of grossEarning (Sec 2.1) or additional on top of it (Sec 2.3) - both models produce components that sum back to the right total either way. */
        BigDecimal totalRemuneration() {
            return basic.add(hra).add(conveyance).add(bonus).add(el);
        }
    }

    /**
     * Sec 2.1 - DAILY/HOURLY (bonus and EL are CARVED OUT of {@code grossEarning}, which the split sums
     * back to exactly). EXACT COMPUTATION ORDER per the spec's own worked example: Basic first, then
     * Bonus/EL (against a bonus base already capped at {@code bonusBaseCeiling}, Sec 3.5 - pass
     * {@code null} for no cap), THEN the remainder is split into HRA/Conveyance - bonus/EL must be known
     * before HRA/Conveyance can be, since they are subtracted from {@code grossEarning} first.
     *
     * <p>{@code bonusPercent}/{@code elPercent} may be {@code null} (no bonus/EL configured) - treated as
     * zero, same null-tolerance convention {@code VacancyCostCalculator.calculate} already uses for its
     * own bonus/EL parameters.</p>
     */
    static ComponentSplit splitCarveOut(BigDecimal grossEarning, BigDecimal minimumWageFloor, BigDecimal bonusPercent,
                                        BigDecimal elPercent, BigDecimal bonusBaseCeiling) {
        BigDecimal basic = percentOf(grossEarning, FIFTY).max(minimumWageFloor);
        BigDecimal bonusBase = bonusBaseCeiling != null ? basic.min(bonusBaseCeiling) : basic;
        BigDecimal bonus = bonusPercent != null ? percentOf(bonusBase, bonusPercent) : ZERO;
        BigDecimal el = elPercent != null ? percentOf(basic, elPercent) : ZERO;
        BigDecimal remaining = grossEarning.subtract(basic).subtract(bonus).subtract(el);
        BigDecimal hra = percentOf(basic, FIFTY).min(remaining);
        BigDecimal conveyance = remaining.subtract(hra);
        return new ComponentSplit(scale(basic), scale(hra), scale(conveyance), scale(bonus), scale(el));
    }

    /**
     * Sec 2.2 - the PIECE_RATE "low-earning day" formula: {@code Basic = E / (1 + b + l)},
     * {@code Bonus = b*Basic}, {@code EL = l*Basic}, {@code HRA = Conveyance = 0}, where {@code b}/{@code l}
     * are {@code bonusPercent}/{@code elPercent} expressed as FRACTIONS (e.g. 8.33% -&gt; 0.0833) - the
     * division is against {@code 1 + fraction + fraction}, not {@code 1 + percent + percent}. Implemented
     * for completeness/testability per this phase's own scope boundary; NOT wired into the live sweep
     * (PIECE_RATE credit generation is deferred - see {@code PayrollCreditService}'s own Javadoc).
     */
    static ComponentSplit splitLowEarning(BigDecimal grossEarning, BigDecimal bonusPercent, BigDecimal elPercent) {
        BigDecimal bonusFraction = (bonusPercent != null ? bonusPercent : ZERO).divide(ONE_HUNDRED, SCALE, RoundingMode.HALF_UP);
        BigDecimal elFraction = (elPercent != null ? elPercent : ZERO).divide(ONE_HUNDRED, SCALE, RoundingMode.HALF_UP);
        BigDecimal divisor = BigDecimal.ONE.add(bonusFraction).add(elFraction);
        BigDecimal basic = grossEarning.divide(divisor, SCALE, RoundingMode.HALF_UP);
        BigDecimal bonus = basic.multiply(bonusFraction);
        BigDecimal el = basic.multiply(elFraction);
        return new ComponentSplit(scale(basic), ZERO, ZERO, scale(bonus), scale(el));
    }

    /**
     * Sec 2.3 - SALARY, for the FULL CALENDAR MONTH (bonus/EL are ADDITIONAL on top of {@code monthlySalary},
     * never subtracted from it before HRA/Conveyance are found - the opposite order from
     * {@link #splitCarveOut}). {@code monthlyElAmount} is already a flat MONTHLY rupee figure (the
     * company's own chosen quantum, {@code Vacancy.elAmount} - confirmed against the real
     * {@code VacancyService}/{@code CreateVacancyRequest} code before writing this, see
     * {@code PayrollSettingKey.DEFAULT_EL_PERCENT}'s own Javadoc), never a percentage - unlike
     * {@link #splitCarveOut}'s {@code elPercent}.
     *
     * <p>Sec 9.1 computes "per credit" (per day), but THIS formula's own worked example is unmistakably
     * monthly (20,000 salary, 30-day month -&gt; 10,000/5,000/5,000/833/833). The only self-consistent
     * reading: the monthly split happens ONCE per credit-generation run (here), then {@link #perDayShare}
     * divides it evenly across the month's real calendar day count for each day's own credit - kept at
     * full {@link #SCALE} precision, never pre-rounded, exactly matching Sec 9.1's "kept to the paisa...
     * rounded once at month end" rule. Flagged as a judgment call, not a literal spec quote, since Sec 9.1
     * and Sec 2.3 are never reconciled explicitly in the source document.</p>
     */
    static ComponentSplit splitSalaryMonthly(BigDecimal monthlySalary, BigDecimal dailyMinimumWage, int daysInMonth,
                                             BigDecimal bonusPercent, BigDecimal monthlyElAmount, BigDecimal bonusBaseCeiling) {
        BigDecimal minimumWageFloor = dailyMinimumWage.multiply(BigDecimal.valueOf(daysInMonth));
        BigDecimal basic = percentOf(monthlySalary, FIFTY).max(minimumWageFloor);
        BigDecimal remaining = monthlySalary.subtract(basic); // bonus/EL NOT subtracted here - see class Javadoc.
        BigDecimal hra = percentOf(basic, FIFTY).min(remaining);
        BigDecimal conveyance = remaining.subtract(hra);
        BigDecimal bonusBase = bonusBaseCeiling != null ? basic.min(bonusBaseCeiling) : basic;
        BigDecimal bonus = bonusPercent != null ? percentOf(bonusBase, bonusPercent) : ZERO;
        BigDecimal el = monthlyElAmount != null ? monthlyElAmount : ZERO;
        return new ComponentSplit(scale(basic), scale(hra), scale(conveyance), scale(bonus), scale(el));
    }

    /** Divides a MONTHLY {@link ComponentSplit} ({@link #splitSalaryMonthly}'s own output) evenly across {@code daysInMonth}, for one day's own credit - see that method's own Javadoc. */
    static ComponentSplit perDayShare(ComponentSplit monthly, int daysInMonth) {
        BigDecimal divisor = BigDecimal.valueOf(daysInMonth);
        return new ComponentSplit(divide(monthly.basic(), divisor), divide(monthly.hra(), divisor),
                divide(monthly.conveyance(), divisor), divide(monthly.bonus(), divisor), divide(monthly.el(), divisor));
    }

    /**
     * Sec 3.5's government-ceiling method: the MONTHLY base bonus is computed against, capped at
     * {@code max(bonusBaseCeilingConstant, dailyMinimumWage * daysInMonth)}. Applies uniformly to every
     * vacancy type (only the PERCENTAGE source differs by type - see {@code PayrollSettingKey.DEFAULT_BONUS_PERCENT}'s
     * own Javadoc); the ceiling itself is the same formula either way.
     */
    static BigDecimal monthlyBonusBaseCeiling(BigDecimal bonusBaseCeilingConstant, BigDecimal dailyMinimumWage, int daysInMonth) {
        BigDecimal monthlyMinimumWageFloor = dailyMinimumWage.multiply(BigDecimal.valueOf(daysInMonth));
        return bonusBaseCeilingConstant.max(monthlyMinimumWageFloor);
    }

    /** {@link #monthlyBonusBaseCeiling} divided evenly across the month, for a non-SALARY credit's own per-day bonus-base cap (there is no separate monthly accumulation step for non-SALARY types - each day's credit is independent, Sec 3.3). */
    static BigDecimal dailyBonusBaseCeiling(BigDecimal bonusBaseCeilingConstant, BigDecimal dailyMinimumWage, int daysInMonth) {
        return divide(monthlyBonusBaseCeiling(bonusBaseCeilingConstant, dailyMinimumWage, daysInMonth), BigDecimal.valueOf(daysInMonth));
    }

    /**
     * Sec 2.4's 50%-wage-test add-back: if the components {@code excludedComponentCodes} flags (resolved
     * by {@code PayComponentLookupService#wageBaseExcludedComponentCodes} from the legacy, read-only catalog -
     * see class Javadoc) sum to MORE
     * than 50% of this credit's own total remuneration, the excess is added back onto {@code Basic} to
     * form the actual statutory base PF/ESIC/gratuity/bonus-base-ceiling are computed against - never
     * Basic alone once this test bites. Returns {@code split.basic()} unchanged when the wall is not
     * breached (the ordinary case).
     */
    static BigDecimal statutoryBase(ComponentSplit split, Set<String> excludedComponentCodes) {
        BigDecimal excluded = ZERO;
        if (excludedComponentCodes.contains("HRA")) {
            excluded = excluded.add(split.hra());
        }
        if (excludedComponentCodes.contains("CONVEYANCE")) {
            excluded = excluded.add(split.conveyance());
        }
        if (excludedComponentCodes.contains("BONUS")) {
            excluded = excluded.add(split.bonus());
        }
        if (excludedComponentCodes.contains("EL")) {
            excluded = excluded.add(split.el());
        }
        BigDecimal halfTotalRemuneration = percentOf(split.totalRemuneration(), FIFTY);
        BigDecimal excess = excluded.subtract(halfTotalRemuneration);
        BigDecimal addBack = excess.signum() > 0 ? excess : ZERO;
        return scale(split.basic().add(addBack));
    }

    private static BigDecimal percentOf(BigDecimal base, BigDecimal percent) {
        return base.multiply(percent).divide(ONE_HUNDRED, SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal divide(BigDecimal dividend, BigDecimal divisor) {
        return dividend.divide(divisor, SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale(BigDecimal value) {
        return value.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
