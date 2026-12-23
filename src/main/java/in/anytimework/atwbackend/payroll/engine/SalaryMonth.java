package in.anytimework.atwbackend.payroll.engine;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * The Salary month formula (plan §5 "Salary month", Example 4): <b>salary × employed days ÷ days in month − unpaid
 * absences × salary ÷ M</b>, never below 0. M is the real days in the month (Payroll Setting "Month days" =
 * Calendar) or N (Fixed N days).
 *
 * <p>Payroll pays it as one Salary day credit for every employed calendar day except an unpaid absence, each worth
 * salary ÷ days in month (working days, week-offs and festival days alike: the week-off fix). In Calendar mode those
 * credits already make the month. In Fixed mode a month-end adjustment line corrects the absence cut from salary ÷ days
 * in month to salary ÷ N, and never takes the month below 0.</p>
 *
 * <p>Example 4 (₹20,000, 31-day month, 2 unpaid absences): the credits give 18,709.68; Calendar keeps it; Fixed 26 adds
 * an adjustment of −248.14, so the month is 18,461.54. Joining on the 15th gives 20,000 × 17 ÷ 31 = 10,967.74.</p>
 *
 * <p>Pure, BigDecimal only (design D12): every amount is exact to {@link PayCalculator#MC}; the caller rounds.</p>
 */
public final class SalaryMonth {

    private SalaryMonth() {
    }

    /**
     * One worker-month.
     *
     * @param creditsTotal what the Salary day credits pay: salary × (employed days − unpaid absences) ÷ days in month
     * @param adjustment   the month-end adjustment line: 0 in Calendar mode; in Fixed mode the correction to the
     *                     absence cut (negative when N is below the days in the month), limited so the month never
     *                     goes below 0
     * @param monthTotal   {@code creditsTotal + adjustment}, never below 0
     */
    public record Result(BigDecimal creditsTotal, BigDecimal adjustment, BigDecimal monthTotal) {
    }

    /**
     * Works out one Salary month.
     *
     * @param salary          the month's salary (0 or more)
     * @param daysInMonth     the real days in the month (28-31)
     * @param employedDays    the calendar days the worker was employed in the month (joining day to leaving day)
     * @param unpaidAbsences  the employed days that were unpaid absences (no credit)
     * @param absenceDivisor  M: {@code daysInMonth} for Calendar mode, N for Fixed mode (above 0)
     * @throws IllegalArgumentException for counts that can't happen (more absences than employed days ...)
     */
    public static Result calculate(BigDecimal salary, int daysInMonth, int employedDays, int unpaidAbsences,
                                   int absenceDivisor) {
        Objects.requireNonNull(salary, "salary");
        if (salary.signum() < 0) {
            throw new IllegalArgumentException("salary must be 0 or more");
        }
        if (daysInMonth <= 0 || absenceDivisor <= 0) {
            throw new IllegalArgumentException("daysInMonth and absenceDivisor must be above 0");
        }
        if (employedDays < 0 || employedDays > daysInMonth) {
            throw new IllegalArgumentException("employedDays must be 0-" + daysInMonth + ", not " + employedDays);
        }
        if (unpaidAbsences < 0 || unpaidAbsences > employedDays) {
            throw new IllegalArgumentException("unpaidAbsences must be 0-" + employedDays + ", not " + unpaidAbsences);
        }
        BigDecimal dim = BigDecimal.valueOf(daysInMonth);
        BigDecimal creditsTotal = salary.multiply(BigDecimal.valueOf(employedDays - unpaidAbsences), PayCalculator.MC)
                .divide(dim, PayCalculator.MC);
        BigDecimal formula = salary.multiply(BigDecimal.valueOf(employedDays), PayCalculator.MC)
                .divide(dim, PayCalculator.MC)
                .subtract(salary.multiply(BigDecimal.valueOf(unpaidAbsences), PayCalculator.MC)
                        .divide(BigDecimal.valueOf(absenceDivisor), PayCalculator.MC), PayCalculator.MC);
        BigDecimal monthTotal = formula.max(BigDecimal.ZERO);
        return new Result(creditsTotal, monthTotal.subtract(creditsTotal, PayCalculator.MC), monthTotal);
    }
}
