package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.domain.VacancyType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Set;

/**
 * Pure arithmetic for the per-worker cost breakdown ({@link VacancyCostBreakdown}) and the minimum-wage
 * hourly-equivalent check - deliberately its own small, dependency-free class (no repository, no Spring
 * bean, no lookup calls) so the chain is independently unit-testable (see
 * {@code VacancyCostCalculatorTest}) without mocking anything. Every rate/percent this class consumes is
 * already resolved by the caller ({@code VacancyService}) - this class only ever does arithmetic on
 * numbers it is handed.
 *
 * <p><strong>Pay-period conversion.</strong> {@code payRate} is always expressed in the vacancy's OWN pay
 * period (monthly for {@code SALARY}, daily for {@code DAILY}, hourly for {@code HOURLY}, per-piece for
 * {@code PIECE_RATE}). Three conversions are needed against constants that are themselves expressed on a
 * fixed basis ({@code STANDARD_MONTH_DAYS}/{@code NORMAL_WORKING_DAY_HOURS} - both plain counts, not
 * money):
 * <ul>
 *   <li>{@link #toHourlyEquivalent} - an own-period amount -&gt; its hourly equivalent, for the
 *       minimum-wage comparison. {@code SALARY} divides by both constants, {@code DAILY} by the hours
 *       constant only, {@code HOURLY} is unchanged.</li>
 *   <li>{@link #monthlyAmountToOwnPeriod} - the exact inverse direction, for converting the (always
 *       monthly) {@code PF_WAGE_CEILING} down into the vacancy's own pay period so it can be compared
 *       directly against {@code payRate} without first converting {@code payRate} up and back down.</li>
 *   <li>{@link #toDailyEquivalent} - an own-period amount -&gt; its DAILY equivalent, for the gross-pay-cap
 *       comparison against {@code Designation.maxDailyGrossPayCap} (see {@code VacancyService.publish}).
 *       {@code SALARY} divides by {@code STANDARD_MONTH_DAYS} alone (no hours constant - the cap is a
 *       daily rupee figure, not hourly), {@code DAILY} is unchanged. Unlike the two conversions above,
 *       this one is defined ONLY for {@code SALARY}/{@code DAILY} and throws for
 *       {@code HOURLY}/{@code PIECE_RATE} - the gross-pay-cap check itself never applies to those two
 *       types at all (see {@code VacancyService.publish}'s own Javadoc), so its caller always gates by
 *       vacancy type first and this method never needs a defined answer for them.</li>
 * </ul>
 * <strong>{@code PIECE_RATE} is the one type {@link #toHourlyEquivalent}/{@link #monthlyAmountToOwnPeriod}
 * have no principled formula for</strong> - a per-piece rate has no time basis at all (pieces/hour varies
 * per worker, not a fixed business constant). Both methods treat it as unchanged (a 1:1, no-op
 * "conversion"), consistent with how the minimum-wage check itself never hard-blocks a {@code PIECE_RATE}
 * vacancy (see {@code VacancyService.publish}'s own Javadoc) - this is a deliberate, conservative
 * best-effort default, not a confirmed business rule; flagged for developer confirmation the same way
 * {@code VacancyType}'s own Javadoc used to flag the whole gap.</p>
 */
final class VacancyCostCalculator {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
    /** Generous intermediate scale for chained division (hours/day-count divisions rarely terminate exactly) - only ever the LAST step in a chain is rounded to 2dp, see {@link #round}. */
    private static final int INTERMEDIATE_SCALE = 10;

    private VacancyCostCalculator() {
    }

    /**
     * The per-worker cost breakdown stamped by {@link in.anytimework.atwbackend.vacancy.domain.Vacancy#publish}
     * and returned live by {@code VacancyService.costPreview} - same cascading-rounding style as this
     * class always used (each amount rounded to 2dp, {@link RoundingMode#HALF_UP}, immediately after it
     * is computed): {@code rate} = {@code payRate} as-is (own pay period, never converted); {@code bonus}
     * = {@code payRate x bonusPercent%} if set, else zero; {@code el} = {@code elAmount} if set, else
     * zero; {@code employerPf} = {@code employerPfPercent% x min(rate, PF_WAGE_CEILING converted into the
     * vacancy's own pay period)} - the ceiling applies to the wage alone, never to bonus/EL;
     * {@code employerEsi}/{@code gratuity} = their percent of {@code rate} alone, uncapped (the spec gives
     * no ceiling for either); {@code subtotal} = the sum of all six. Every percent parameter is 0 when the
     * caller has already determined that contribution does not apply (e.g. the designation has that
     * statutory head disabled) - this method itself has no opinion on when a percent should be zero.
     */
    static VacancyCostBreakdown calculate(VacancyType vacancyType, BigDecimal payRate, BigDecimal bonusPercent,
                                          BigDecimal elAmount, BigDecimal employerPfPercent, BigDecimal employerEsiPercent,
                                          BigDecimal gratuityPercent, BigDecimal pfWageCeiling, BigDecimal standardMonthDays,
                                          BigDecimal normalWorkingDayHours) {
        BigDecimal rate = round(payRate);
        BigDecimal bonus = bonusPercent != null ? round(percentOf(rate, bonusPercent)) : BigDecimal.ZERO;
        BigDecimal el = elAmount != null ? round(elAmount) : BigDecimal.ZERO;
        BigDecimal ceilingInOwnPeriod = monthlyAmountToOwnPeriod(pfWageCeiling, vacancyType, standardMonthDays, normalWorkingDayHours);
        BigDecimal pfBase = rate.compareTo(ceilingInOwnPeriod) > 0 ? ceilingInOwnPeriod : rate;
        BigDecimal employerPf = round(percentOf(pfBase, employerPfPercent));
        BigDecimal employerEsi = round(percentOf(rate, employerEsiPercent));
        BigDecimal gratuity = round(percentOf(rate, gratuityPercent));
        BigDecimal subtotal = round(rate.add(bonus).add(el).add(employerPf).add(employerEsi).add(gratuity));
        return new VacancyCostBreakdown(rate, bonus, el, employerPf, employerEsi, gratuity, subtotal);
    }

    /**
     * {@code ownPeriodAmount}'s hourly equivalent - see class Javadoc for the per-type formula and the
     * {@code PIECE_RATE} caveat.
     */
    static BigDecimal toHourlyEquivalent(BigDecimal ownPeriodAmount, VacancyType vacancyType, BigDecimal standardMonthDays,
                                         BigDecimal normalWorkingDayHours) {
        return switch (vacancyType) {
            case SALARY -> divide(divide(ownPeriodAmount, standardMonthDays), normalWorkingDayHours);
            case DAILY -> divide(ownPeriodAmount, normalWorkingDayHours);
            case HOURLY, PIECE_RATE -> ownPeriodAmount;
        };
    }

    /**
     * {@code monthlyAmount} (e.g. {@code PF_WAGE_CEILING}, always a monthly figure) converted down into
     * {@code vacancyType}'s own pay period - the exact inverse of {@link #toHourlyEquivalent}'s
     * SALARY/DAILY/HOURLY relationship (extended to a monthly, not hourly, basis). See class Javadoc for
     * the {@code PIECE_RATE} caveat.
     */
    static BigDecimal monthlyAmountToOwnPeriod(BigDecimal monthlyAmount, VacancyType vacancyType, BigDecimal standardMonthDays,
                                               BigDecimal normalWorkingDayHours) {
        return switch (vacancyType) {
            case SALARY, PIECE_RATE -> monthlyAmount;
            case DAILY -> divide(monthlyAmount, standardMonthDays);
            case HOURLY -> divide(divide(monthlyAmount, standardMonthDays), normalWorkingDayHours);
        };
    }

    /**
     * {@code ownPeriodAmount} (rate + bonus + EL, in {@code vacancyType}'s own pay period) converted to
     * its DAILY equivalent, for the gross-pay-cap check against {@code Designation.maxDailyGrossPayCap}
     * (see {@code VacancyService.publish}) - see class Javadoc for the full reasoning. Only ever called
     * for {@code SALARY}/{@code DAILY} - the caller gates by vacancy type first (the gross-pay-cap check
     * does not apply to {@code HOURLY}/{@code PIECE_RATE} at all), so only those two cases are
     * implemented; the other two deliberately throw rather than silently return a meaningless
     * "equivalent" that nothing should ever compare against.
     */
    static BigDecimal toDailyEquivalent(BigDecimal ownPeriodAmount, VacancyType vacancyType, BigDecimal standardMonthDays) {
        return switch (vacancyType) {
            case SALARY -> round(divide(ownPeriodAmount, standardMonthDays));
            case DAILY -> ownPeriodAmount;
            case HOURLY, PIECE_RATE -> throw new IllegalArgumentException(
                    "toDailyEquivalent is only defined for SALARY/DAILY - caller must gate by vacancy type first");
        };
    }

    /**
     * The hourly-equivalent minimum-wage comparison base: {@code payRate}'s hourly equivalent, minus the
     * hourly-equivalent rupee contribution of whichever of {@code excludedComponentCodes} map to a known
     * vacancy field. Deliberately does NOT hardcode "bonus and EL" as a literal condition - it loops over
     * whatever codes the caller passes (resolved by {@code PayComponentLookupService}, data-driven) and
     * matches each against the vacancy's own known fields: {@code "BONUS"} -&gt; {@code bonusPercent}
     * (converted to a rupee amount first, then to its hourly equivalent), {@code "EL"} -&gt;
     * {@code elAmount} (already a rupee amount). A code with no corresponding {@code case} here
     * (including, today, {@code "NIGHT_ALLOWANCE"}) is a no-op - exactly as the governing spec intends. Since
     * payroll redesign step 1b those codes come from the legacy, read-only pay component catalog (no admin API
     * any more), so the set no longer changes until a later redesign step replaces this check (plan §13).
     */
    static BigDecimal hourlyEquivalentWageBase(VacancyType vacancyType, BigDecimal payRate, BigDecimal bonusPercent,
                                               BigDecimal elAmount, Set<String> excludedComponentCodes,
                                               BigDecimal standardMonthDays, BigDecimal normalWorkingDayHours) {
        BigDecimal hourlyWage = toHourlyEquivalent(payRate, vacancyType, standardMonthDays, normalWorkingDayHours);
        for (String code : excludedComponentCodes) {
            BigDecimal ownPeriodAmount = switch (code) {
                case "BONUS" -> bonusPercent != null ? percentOf(payRate, bonusPercent) : null;
                case "EL" -> elAmount;
                default -> null;
            };
            if (ownPeriodAmount != null) {
                hourlyWage = hourlyWage.subtract(toHourlyEquivalent(ownPeriodAmount, vacancyType, standardMonthDays, normalWorkingDayHours));
            }
        }
        return round(hourlyWage);
    }

    private static BigDecimal percentOf(BigDecimal base, BigDecimal percent) {
        return base.multiply(percent).divide(ONE_HUNDRED, INTERMEDIATE_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal divide(BigDecimal dividend, BigDecimal divisor) {
        return dividend.divide(divisor, INTERMEDIATE_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal round(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
